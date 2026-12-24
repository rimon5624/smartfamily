package com.rimon.smartfamily

import android.graphics.Bitmap
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rimon.smartfamily.data.db.BudgetEntryEntity
import com.rimon.smartfamily.data.db.ChoreEntity
import com.rimon.smartfamily.data.db.RecurringPaymentEntity
import com.rimon.smartfamily.model.AppModule
import com.rimon.smartfamily.model.ItemDraft
import com.rimon.smartfamily.smart.Cities
import com.rimon.smartfamily.smart.EmptyAreas
import com.rimon.smartfamily.sync.SupabaseApi
import com.rimon.smartfamily.sync.SupabaseException
import com.rimon.smartfamily.sync.TableSync
import com.rimon.smartfamily.sync.generatedTableSyncs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class V30Test {
    @get:Rule val compose = createEmptyComposeRule()
    @get:Rule val perm: androidx.test.rule.GrantPermissionRule = androidx.test.rule.GrantPermissionRule.grant(android.Manifest.permission.POST_NOTIFICATIONS)
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val c get() = (ctx as SmartFamilyApp).container
    private val zone = ZoneId.of("Asia/Jerusalem")
    private lateinit var fam: String
    private lateinit var me: String

    @Before fun setUp() = runBlocking<Unit> {
        MainActivity.pendingRoute.value = null; MainActivity.focus.value = null
        c.settings.setOnboardingDone(true); c.settings.setLastSeenVersion(BuildConfig.VERSION_NAME); c.settings.setUpdateChecks(false); c.settings.setAppLock(false)
        if (c.db.families().all().none { it.deletedAt == null }) c.settings.setActiveFamily(c.families.createFamily("משפחת בדיקה", AppModule.entries.toSet()).id)
        fam = c.settings.current().activeFamilyId; me = c.settings.current().userId
    }
    private fun ms(d: LocalDate, minute: Int) = d.atTime(LocalTime.of(minute / 60, minute % 60)).atZone(zone).toInstant().toEpochMilli()

    /** A chore marked before its time does not come back for the same time; a late or a snoozed one behaves as before. */
    @Test fun a1_earlyChoreIsDoneForThatTime() = runBlocking {
        val city = Cities.byKey("jerusalem"); val now = System.currentTimeMillis(); val today = LocalDate.now(zone)
        fun next(ch: ChoreEntity) = c.homeLife.nextDue(ch, c.homeLife.countedFrom(ch, city), city)
        val base = ChoreEntity(id = "v30", familyId = fam, title = "כלים", createdBy = me)
        // the regular time is always in the future here: whatever nextDue gives for "now"
        for (s in listOf(base.copy(schedule = "DAILY", timeOfDay = 18 * 60), base.copy(schedule = "WEEKLY", weekdays = 0b0010010, timeOfDay = 18 * 60), base.copy(schedule = "BEFORE_SHABBAT", hoursBeforeShabbat = 3))) {
            val due = c.homeLife.nextDue(s, now, city)
            assertTrue("${s.schedule}: the same time came back", next(s.copy(nextDue = due)) > due + 3_600_000L)
            assertEquals("${s.schedule}: a late one is counted from now", due, next(s.copy(nextDue = now - 3_600_000L)))
        }
        val daily = base.copy(schedule = "DAILY", timeOfDay = 18 * 60)
        assertEquals("a day later", Instant.ofEpochMilli(c.homeLife.nextDue(daily, now, city)).atZone(zone).toLocalDate().plusDays(1),
            Instant.ofEpochMilli(next(daily.copy(nextDue = c.homeLife.nextDue(daily, now, city)))).atZone(zone).toLocalDate())
        val snoozed = daily.copy(nextDue = c.homeLife.nextDue(daily, now, city) + 7 * 60_000L)
        assertEquals("a snoozed one is counted from now", c.homeLife.nextDue(daily, now, city), next(snoozed))
    }

    /** A change the server refuses is listed, "Try again" sends it once more, and it leaves the list when it arrives. */
    @Test fun a2_refusedChangeIsShown() = runBlocking {
        c.rejected.rows.value.forEach { c.rejected.dismiss(it) }
        @Suppress("UNCHECKED_CAST") val t = generatedTableSyncs(c.db).first { it.table == "budget_entries" } as TableSync<BudgetEntryEntity>
        t.onRejected = c.rejected::add; t.onArrived = c.rejected::arrived
        val dao = c.db.budgetEntrys()
        dao.dirty().map { it.id }.chunked(500).forEach { dao.markClean(it) }
        var refuse = true
        val api = object : SupabaseApi(c.crypto, { "https://test.invalid" to "k" }) {
            override suspend fun upsert(table: String, rowsJson: String, onConflict: String) {
                if (refuse && rowsJson.contains("v30-bad")) throw SupabaseException(403, "new row violates row-level security policy")
            }
        }
        val now = System.currentTimeMillis()
        dao.upsert(BudgetEntryEntity(id = "v30-bad", familyId = fam, amount = 10.0, note = "נדחה", date = now, createdBy = me))
        dao.upsert(BudgetEntryEntity(id = "v30-good", familyId = fam, amount = 20.0, note = "עבר", date = now, createdBy = me))
        t.push(api)
        assertEquals(listOf("נדחה"), c.rejected.rows.value.map { it.title }); assertTrue("one bad row must not block the rest", dao.dirty().isEmpty())
        c.rejected.retry(c.rejected.rows.value.first())
        assertEquals(listOf("v30-bad"), dao.dirty().map { it.id })
        refuse = false; t.push(api)
        assertTrue(c.rejected.rows.value.isEmpty())
        listOf("v30-bad", "v30-good").forEach { id -> dao.upsert(dao.get(id)!!.copy(deletedAt = 1L)) }
    }

    /** Only features without anything in them are offered. */
    @Test fun a3_emptyFeatures() = runBlocking {
        val l = c.shopping.createList(fam, "v30", me); c.shopping.addItems(l.id, listOf(ItemDraft("חלב v30")), me)
        assertTrue("חלב v30" in c.db.listItems().observeMissing(fam).first())
        val f = EmptyAreas.find(c.db, fam, AppModule.entries.toSet())
        assertFalse(AppModule.SHOPPING in f); assertFalse(AppModule.PARCELS in f); assertFalse(AppModule.SHABBAT in f)
        // in a family that does not exist everything is empty
        val all = EmptyAreas.find(c.db, "nobody", AppModule.entries.toSet())
        assertTrue(AppModule.SHOPPING in all && AppModule.POLLS in all && AppModule.KNOWLEDGE in all && AppModule.BUDGET in all); assertFalse(AppModule.CHAT in all)
        assertTrue(EmptyAreas.find(c.db, "nobody", setOf(AppModule.CHAT)).isEmpty())
        c.shopping.deleteList(l.id)
    }

    private fun has(t: String) = runCatching { compose.onAllNodesWithTag(t, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)
    private fun shot(n: String) {
        compose.waitForIdle(); Thread.sleep(700)
        val dir = File(ctx.getExternalFilesDir(null), "screens").apply { mkdirs() }
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { b -> File(dir, "v30_$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) } }
    }

    @Test fun b1_nowScreen() {
        com.rimon.smartfamily.security.Sensitive.allowCaptureForTests = true
        val today = LocalDate.now(); val now = System.currentTimeMillis()
        runBlocking {
            c.settings.setSecureScreens(false)
            c.db.budgetEntrys().upsert(BudgetEntryEntity(id = "v30-in", familyId = fam, kind = "INCOME", amount = 60_000.0, category = "salary", note = "משכורת v30", date = now, createdBy = me))
            c.db.recurringPayments().upsert(RecurringPaymentEntity(id = "v30-b", familyId = fam, title = "חשמל v30", amount = 412.0, nextDate = today.plusDays(2).toString(), createdBy = me))
            c.rejected.add("budget_entries", "id", "v30-x", "{\"note\":\"קניות\"}", "row-level security")
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                compose.waitUntil(20_000) { has("screen_now") }
                compose.waitUntil(10_000) { has("now_safe") }; assertTrue(has("now_rejected"))
                shot("1_now")
                compose.onNodeWithTag("now_rejected").performClick(); compose.waitUntil(5_000) { has("dialog_title") }; shot("2_refused")
                backOnDialog(); compose.waitUntil(5_000) { !has("dialog_title") }
                runCatching { compose.onNodeWithTag("screen_now").performScrollToNode(hasTestTag("now_empty_areas")) }
                shot("3_now_bottom")
                if (has("ea_choose")) {
                    compose.onNodeWithTag("ea_choose").performClick(); compose.waitUntil(5_000) { has("ea_hide") }; shot("4_hide")
                    backOnDialog(); compose.waitUntil(5_000) { !has("dialog_title") }
                }
                // the card opens the budget; the bar's Home button comes back to "Now"
                compose.onNodeWithTag("screen_now").performScrollToNode(hasTestTag("now_money"))
                compose.onNodeWithTag("now_money").performClick(); compose.waitUntil(8_000) { has("area_money") }
                compose.onNodeWithTag("nav_home").performClick(); compose.waitUntil(8_000) { has("screen_now") }
            }
        } finally { runBlocking {
            c.db.budgetEntrys().upsert(c.db.budgetEntrys().get("v30-in")!!.copy(deletedAt = 1L)); c.db.recurringPayments().upsert(c.db.recurringPayments().get("v30-b")!!.copy(deletedAt = 1L))
            c.rejected.rows.value.forEach { c.rejected.dismiss(it) }
        } }
    }
}
