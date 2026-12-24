package com.rimon.smartfamily

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rimon.smartfamily.data.db.AppDatabase
import com.rimon.smartfamily.data.db.BudgetEntryEntity
import com.rimon.smartfamily.data.db.ChoreEntity
import com.rimon.smartfamily.data.prefs.AppSettings
import com.rimon.smartfamily.data.prefs.SettingsStore
import com.rimon.smartfamily.data.repo.HomeLifeRepository
import com.rimon.smartfamily.data.repo.ShoppingRepository
import com.rimon.smartfamily.model.ItemDraft
import com.rimon.smartfamily.smart.Cities
import com.rimon.smartfamily.sync.SupabaseApi
import com.rimon.smartfamily.sync.SyncEngine
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 3.1: two phones of one family. Each has its own database and its own sync engine (the app's real one); between them a
 * small server in memory that behaves like ours — it stamps every row with its own rising time and hands out what changed.
 */
@RunWith(AndroidJUnit4::class)
class TwoPhonesTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val app get() = (ctx as SmartFamilyApp).container

    private class Server { val tables = HashMap<String, LinkedHashMap<String, JsonObject>>(); var clock = 1_000L }

    private inner class Phone(val me: String, val server: Server) {
        val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).build()
        private val pulls = HashMap<String, Long>()
        /** Runs once, while the next rows are on their way to the server. */
        var whileSending: (suspend () -> Unit)? = null
        private val settings = object : SettingsStore(ctx) {
            override suspend fun current() = AppSettings(userId = me, supabaseUrl = "https://test.invalid", supabaseAnonKey = "k", repairedV201 = true)
            override suspend fun lastPull(table: String) = pulls[table] ?: 0L
            override suspend fun setLastPull(table: String, value: Long) { pulls[table] = value }
            override suspend fun resetPulls(tables: List<String>) { tables.forEach { pulls.remove(it) } }
            override suspend fun setSyncResult(at: Long, error: String) { assertEquals("sync of $me", "", error) }
        }
        private val api = object : SupabaseApi(app.crypto, { "https://test.invalid" to "k" }) {
            override val isSignedIn get() = true
            override suspend fun upsert(table: String, rowsJson: String, onConflict: String) {
                whileSending?.let { whileSending = null; it() }
                val t = server.tables.getOrPut(table) { LinkedHashMap() }
                (json.parseToJsonElement(rowsJson) as JsonArray).forEach { r -> val o = r.jsonObject
                    t[o[onConflict]!!.jsonPrimitive.content] = JsonObject(o + ("updated_at" to JsonPrimitive(++server.clock))) }
            }
            override suspend fun changedSince(table: String, since: Long, limit: Int): String =
                JsonArray(server.tables[table].orEmpty().values.filter { it["updated_at"]!!.jsonPrimitive.long > since }.sortedBy { it["updated_at"]!!.jsonPrimitive.long }.take(limit)).toString()
        }
        private val engine = SyncEngine(db, api, settings)
        val shopping = ShoppingRepository(db) { }
        val life = HomeLifeRepository(db) { }
        suspend fun sync() { engine.syncNow().getOrThrow() }
    }

    private lateinit var a: Phone; private lateinit var b: Phone
    private val city = Cities.byKey("jerusalem")

    @Before fun setUp() { val s = Server(); a = Phone("parent-a", s); b = Phone("parent-b", s) }
    @After fun tearDown() { a.db.close(); b.db.close() }
    private suspend fun meet() { a.sync(); b.sync(); a.sync(); b.sync() }
    private fun entry(id: String, amount: Double, note: String = "x") = BudgetEntryEntity(id = id, familyId = "f", amount = amount, note = note, date = 1L, createdBy = "u")

    @Test fun whatOneWritesTheOtherSees() = runBlocking {
        a.db.budgetEntrys().upsert(entry("1", 50.0)); b.db.budgetEntrys().upsert(entry("2", 70.0)); meet()
        val l = a.db.budgetEntrys().all().sortedBy { it.id }
        assertEquals(listOf(50.0, 70.0), l.map { it.amount }); assertEquals(l, b.db.budgetEntrys().all().sortedBy { it.id })
        // more than one page
        a.db.budgetEntrys().upsertAll((1..1203).map { entry("p$it", it.toDouble()) }); meet()
        assertEquals(1205, b.db.budgetEntrys().all().size)
    }

    @Test fun oneListTwoPeopleAtTheShop() = runBlocking {
        val l = a.shopping.createList("f", "סופר", "parent-a")
        a.shopping.addItems(l.id, listOf(ItemDraft("חלב"), ItemDraft("לחם"), ItemDraft("ביצים")), "parent-a"); meet()
        fun id(name: String) = runBlocking { b.db.listItems().forList(l.id).first { it.name == name }.id }
        // each ticks something else, with no network
        a.shopping.toggle(id("חלב"), "parent-a"); b.shopping.toggle(id("לחם"), "parent-b"); b.shopping.deleteItem(id("ביצים")); meet()
        for (p in listOf(a, b)) assertEquals("phone ${p.me}", mapOf("חלב" to true, "לחם" to true), p.db.listItems().forList(l.id).associate { it.name to it.checked })
    }

    @Test fun sameRowChangedOnBothEndsTheSameOnBoth() = runBlocking {
        a.db.budgetEntrys().upsert(entry("1", 50.0)); meet()
        val row = a.db.budgetEntrys().get("1")!!
        a.db.budgetEntrys().upsert(row.copy(amount = 60.0, dirty = true)); b.db.budgetEntrys().upsert(row.copy(note = "אחר", dirty = true)); meet()
        assertEquals(a.db.budgetEntrys().get("1"), b.db.budgetEntrys().get("1"))
        assertTrue(a.db.budgetEntrys().dirty().isEmpty() && b.db.budgetEntrys().dirty().isEmpty())
    }

    @Test fun changeWhileSendingReachesTheOther() = runBlocking {
        a.db.budgetEntrys().upsert(entry("1", 50.0))
        a.whileSending = { a.db.budgetEntrys().upsert(entry("1", 80.0, "תוקן")) }
        a.sync(); assertEquals("the older copy came back", 80.0, a.db.budgetEntrys().get("1")!!.amount, 0.001)
        meet(); assertEquals(80.0, b.db.budgetEntrys().get("1")!!.amount, 0.001)
    }

    @Test fun choreMarkedByBothCountsOnce() = runBlocking {
        a.life.saveChore(ChoreEntity(id = "c", familyId = "f", title = "כלים", schedule = "DAILY", points = 5, nextDue = 1000L, createdBy = "parent-a"), city); meet()
        assertNotNull(b.db.chores().get("c"))
        assertTrue(a.life.complete("c", "child", false, city, seen = 0L)); assertTrue(b.life.complete("c", "child", false, city, seen = 0L)); meet()
        for (p in listOf(a, b)) { assertEquals(1, p.db.choreCompletions().all().size); assertEquals("phone ${p.me}", 5, p.db.pointsEntrys().all().sumOf { it.delta }) }
        // and a reminder that is still open on the other phone does nothing
        val seen = a.db.chores().get("c")!!.lastDoneAt!!
        a.life.complete("c", "child", false, city, seen = seen); meet()
        assertEquals(false, b.life.complete("c", "child", false, city, seen = seen))
    }

    @Test fun deletedStaysDeleted() = runBlocking {
        a.db.budgetEntrys().upsert(entry("1", 50.0)); meet()
        b.db.budgetEntrys().upsert(b.db.budgetEntrys().get("1")!!.copy(deletedAt = 5L, dirty = true)); meet()
        assertNotNull(a.db.budgetEntrys().get("1")!!.deletedAt)
    }
}
