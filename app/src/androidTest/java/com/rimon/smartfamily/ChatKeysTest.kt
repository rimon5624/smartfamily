package com.rimon.smartfamily

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rimon.smartfamily.data.db.AppDatabase
import com.rimon.smartfamily.data.db.ChatEntity
import com.rimon.smartfamily.data.db.KidProfileEntity
import com.rimon.smartfamily.data.db.MemberEntity
import com.rimon.smartfamily.data.repo.ChatRepository
import com.rimon.smartfamily.data.repo.MessagePayload
import com.rimon.smartfamily.security.ChatCrypto
import com.rimon.smartfamily.security.KeystoreCrypto
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 3.2.1: who can read what in the family chat when children's tablets join. Every phone has its own database and its own keys. */
@RunWith(AndroidJUnit4::class)
class ChatKeysTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val app get() = (ctx as SmartFamilyApp).container

    private inner class Phone(var me: String, n: Int) {
        val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).build()
        val crypto = ChatCrypto(KeystoreCrypto(ctx, "chat_keys_test_$n")).also { it.newIdentity() }
        val chat = ChatRepository(db, crypto, app.api) { }
        /** Each message: its text, "before" (from before I joined) or "locked". */
        suspend fun reads(id: String): List<String> {
            val epochs = chat.observeMyEpochs(id).first(); chat.keepOnly(id, epochs)
            return db.chatMessages().all().filter { it.chatId == id }.sortedBy { it.sentAt }.map { m -> chat.decrypt(m)?.text ?: if (chat.isBefore(m, epochs)) "before" else "locked" }
        }
    }
    private val phones = ArrayList<Phone>()
    private lateinit var dad: Phone; private lateinit var mom: Phone
    private fun phone(me: String) = Phone(me, phones.size).also { phones += it }

    @Before fun setUp() { dad = phone("dad"); mom = phone("mom") }
    @After fun tearDown() { phones.forEach { it.crypto.newIdentity(); it.db.close() } }

    /** What changed on any phone reaches all the others. */
    private suspend fun exchange() = phones.forEach { p ->
        val a = p.db.userKeys().dirty(); val b = p.db.chats().dirty(); val c = p.db.chatKeys().dirty(); val d = p.db.chatMessages().dirty(); val e = p.db.members().all().filter { it.dirty }; val f = p.db.kidProfiles().dirty()
        phones.forEach { q -> q.db.userKeys().upsertAll(a.map { it.copy(dirty = false) }); q.db.chats().upsertAll(b.map { it.copy(dirty = false) }); q.db.chatKeys().upsertAll(c.map { it.copy(dirty = false) })
            q.db.chatMessages().upsertAll(d.map { it.copy(dirty = false) }); e.forEach { m -> q.db.members().upsert(m.copy(dirty = false)) }; q.db.kidProfiles().upsertAll(f.map { it.copy(dirty = false) }) }
    }
    private suspend fun settle() = repeat(4) { exchange(); phones.forEach { it.chat.maintain(it.me) }; exchange() }
    private suspend fun member(id: String, user: String, role: String) = dad.db.members().upsert(MemberEntity(id = id, familyId = "f", userId = user, displayName = user, role = role))
    private suspend fun kid(id: String, history: Boolean) = dad.db.kidProfiles().upsert(KidProfileEntity(id = id, familyId = "f", history = history))
    private suspend fun say(p: Phone, text: String) { p.chat.send(p.db.chats().familyChat("f")!!, p.me, MessagePayload(text = text), "text"); Thread.sleep(3); exchange() }
    private suspend fun family(): String {
        member("m1", "dad", "OWNER"); member("m2", "mom", "ADMIN"); member("k1", "child-one", "CHILD"); member("k2", "child-two", "CHILD"); kid("k1", false); kid("k2", false)
        exchange(); phones.forEach { it.chat.ensureMyKey("f", it.me) }; exchange()
        val c = dad.chat.createChat("f", "dad", "FAMILY", "", listOf("mom", "child-one", "child-two")); settle(); say(dad, "ישן"); return c.id
    }
    private suspend fun chat(id: String): ChatEntity = dad.db.chats().get(id)!!

    @Test fun aNewTabletReadsFromNowOnAndOlderOnesOnlyWhenAllowed() = runBlocking {
        val id = family()
        member("k1", "one", "CHILD"); val t1 = phone("one"); exchangeAll(); settle()
        say(dad, "אחרי הראשון"); say(t1, "שלום")
        assertEquals(listOf("before", "אחרי הראשון", "שלום"), t1.reads(id)); assertEquals(listOf("ישן", "אחרי הראשון", "שלום"), mom.reads(id))
        member("k2", "two", "CHILD"); val t2 = phone("two"); exchangeAll(); settle(); say(mom, "כולם")
        assertEquals(listOf("before", "before", "before", "כולם"), t2.reads(id)); assertEquals(listOf("before", "אחרי הראשון", "שלום", "כולם"), t1.reads(id))
        // the parents open the older messages for one child, and close them again
        kid("k2", true); settle(); assertEquals(listOf("ישן", "אחרי הראשון", "שלום", "כולם"), t2.reads(id)); assertEquals("before", t1.reads(id).first())
        kid("k2", false); settle(); assertEquals(listOf("before", "before", "before", "כולם"), t2.reads(id))
        kid("k2", true); settle(); assertEquals("ישן", t2.reads(id).first())
        val e = chat(id).epoch; repeat(3) { settle() }; assertEquals("the key changes without a reason", e, chat(id).epoch); assertEquals(3, e)
    }

    @Test fun allowedBeforehandAndASecondDeviceChangeNoKey() = runBlocking {
        val id = family(); kid("k1", true)
        member("k1", "one", "CHILD"); val t1 = phone("one"); exchangeAll(); settle()
        assertEquals(1, chat(id).epoch); assertEquals(listOf("ישן"), t1.reads(id))
        kid("k2", false); member("k2", "two", "CHILD"); val t2 = phone("two"); exchangeAll(); settle(); say(t2, "אני"); assertEquals(2, chat(id).epoch)
        // the same child on another tablet: the key stays, and it reads what the first tablet could
        val again = phone("two"); exchangeAll(); settle(); say(dad, "שוב"); assertEquals(2, chat(id).epoch); assertEquals(listOf("before", "אני", "שוב"), again.reads(id))
    }

    /** The bug of 3.2.0: for a moment the members say "child-one" and the chat says "one" (or the other way), and that counted as leaving. */
    @Test fun theSameChildUnderTwoIdsIsNotSomebodyLeaving() = runBlocking {
        val id = family(); val before = chat(id)
        dad.db.chats().upsert(before.copy(members = "dad,mom,one,child-two", dirty = false)); dad.chat.maintain("dad")
        assertEquals(before.epoch, chat(id).epoch); assertTrue("one" in chat(id).members.split(','))
        dad.db.chats().upsert(before.copy(dirty = false)); member("k1", "one", "CHILD"); dad.chat.maintain("dad")
        assertEquals(before.epoch, chat(id).epoch); assertEquals(setOf("dad", "mom", "one", "child-two"), chat(id).members.split(',').toSet())
        // somebody who really leaves still changes the key
        dad.db.members().upsert(dad.db.members().get("m2")!!.copy(deletedAt = 5L)); dad.chat.maintain("dad"); assertEquals(before.epoch + 1, chat(id).epoch)
    }

    /** A phone that joins receives everything the server has, and publishes its key. */
    private suspend fun exchangeAll() {
        exchange(); val n = phones.last()
        n.db.userKeys().upsertAll(dad.db.userKeys().all()); n.db.chats().upsertAll(dad.db.chats().all()); n.db.chatKeys().upsertAll(dad.db.chatKeys().all()); n.db.chatMessages().upsertAll(dad.db.chatMessages().all())
        dad.db.members().all().forEach { n.db.members().upsert(it) }; n.db.kidProfiles().upsertAll(dad.db.kidProfiles().all())
    }
}
