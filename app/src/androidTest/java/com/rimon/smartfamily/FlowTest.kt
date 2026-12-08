package com.rimon.smartfamily

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rimon.smartfamily.model.AppModule
import com.rimon.smartfamily.security.ChatCrypto
import com.rimon.smartfamily.security.KeystoreCrypto
import com.rimon.smartfamily.smart.SpeechParser
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** 2.5: the main flows end to end on a real device — two phones in one chat, and a backup that really restores. */
@RunWith(AndroidJUnit4::class)
class FlowTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val c get() = (ctx.applicationContext as SmartFamilyApp).container

    /** Two phones (separate key stores) share a chat key; a member who left cannot read the new key. */
    @Test fun twoPhonesChat() {
        val a = ChatCrypto(KeystoreCrypto(ctx, "flow_phone_a"))
        val b = ChatCrypto(KeystoreCrypto(ctx, "flow_phone_b"))
        val left = ChatCrypto(KeystoreCrypto(ctx, "flow_phone_c"))
        val key = a.newChatKey()
        val sealedForB = a.seal(key, b.publicKeyset(), "chat|test|1")
        val bKey = b.open(sealedForB, "chat|test|1")
        assertArrayEquals(key, bKey)
        val (nonce, ct) = a.encrypt(key, "שלום מהטלפון השני".toByteArray(), "msg|test|1")
        assertEquals("שלום מהטלפון השני", String(b.decrypt(bKey!!, nonce, ct, "msg|test|1")!!))
        // the key sealed for B does not open on another phone, and the wrong context is refused
        assertNull(left.open(sealedForB, "chat|test|1"))
        assertNull(b.open(sealedForB, "chat|test|2"))
        // after someone leaves: a new key, sealed only to those who stay
        val key2 = a.newChatKey()
        assertNull(left.open(a.seal(key2, b.publicKeyset(), "chat|test|2"), "chat|test|2"))
        assertNull(b.decrypt(key2, nonce, ct, "msg|test|1"))   // old messages need the old key
    }

    /** Export → check the file → wrong password refused → restore brings the data back. */
    @Test fun backupRoundTrip() = runBlocking {
        c.settings.setOnboardingDone(true)
        if (c.db.families().all().none { it.deletedAt == null }) c.settings.setActiveFamily(c.families.createFamily("משפחת גיבוי", AppModule.entries.toSet()).id)
        val fam = c.settings.current().activeFamilyId
        val uid = c.settings.current().userId
        val list = c.shopping.observeLists(fam).first().firstOrNull() ?: c.shopping.createList(fam, "רשימת בדיקה", uid)
        c.shopping.addItems(list.id, SpeechParser.parse("חלב גיבוי"), uid)
        val file = File(ctx.cacheDir, "flow-backup.sfbackup").apply { delete() }
        val uri = Uri.fromFile(file)
        c.backup.export(uri, "Backup-Test-2025!", uid)
        assertTrue(file.length() > 100)

        val inspected = c.backup.inspect(uri, "Backup-Test-2025!")
        assertTrue(inspected.total > 0)
        assertTrue(inspected.families.isNotEmpty())
        try { c.backup.inspect(uri, "wrong-password"); fail("a wrong password must be refused") }
        catch (_: com.rimon.smartfamily.backup.WrongPasswordException) { }

        // delete the item, then restore: it is back
        val item = c.db.listItems().observeOpenInFamily(fam).first().first { it.name.contains("חלב גיבוי") }
        c.shopping.deleteItem(item.id)
        assertTrue(c.db.listItems().observeOpenInFamily(fam).first().none { it.id == item.id })
        c.backup.restore(inspected.payload)
        assertTrue(c.db.listItems().observeOpenInFamily(fam).first().any { it.id == item.id })
    }
}
