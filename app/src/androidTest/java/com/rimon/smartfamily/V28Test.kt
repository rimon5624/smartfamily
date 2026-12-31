package com.rimon.smartfamily

import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.core.view.WindowInsetsControllerCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.rimon.smartfamily.data.db.BudgetEntryEntity
import com.rimon.smartfamily.data.db.EventEntity
import com.rimon.smartfamily.data.db.FamilyDateEntity
import com.rimon.smartfamily.data.db.RecurringPaymentEntity
import com.rimon.smartfamily.data.prefs.ThemeMode
import com.rimon.smartfamily.model.AppModule
import com.rimon.smartfamily.smart.Bills
import com.rimon.smartfamily.smart.CardInfo
import com.rimon.smartfamily.smart.CardSpend
import com.rimon.smartfamily.smart.Ics
import com.rimon.smartfamily.smart.IcsSubscriptions
import com.rimon.smartfamily.smart.MerchantAlias
import com.rimon.smartfamily.smart.Reminders
import com.rimon.smartfamily.smart.SentLog
import com.rimon.smartfamily.smart.Zmanim
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Date

/** 2.8: reminders shown once, card messages as received, fixed names, bills, and the system bars. */
@RunWith(AndroidJUnit4::class)
class V28Test {
    @get:Rule val compose = createEmptyComposeRule()
    @get:Rule val perm: GrantPermissionRule = GrantPermissionRule.grant(android.Manifest.permission.POST_NOTIFICATIONS, android.Manifest.permission.RECEIVE_SMS)
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = inst.targetContext.applicationContext
    private val c get() = (ctx as SmartFamilyApp).container
    private val il = ZoneId.of("Asia/Jerusalem")
    private lateinit var fam: String
    private lateinit var me: String

    private val shein = "שלום,\nבכרטיסך 3239 אושרה עסקה ב-22/12 בסך 111.96 ILS בPAYPAL *SHEIN - SINGAPORE.\nלמידע נוסף באפליקציה ובאתר: https://isracard.onelink.me/bajD/6x5cat4g.\nלשירותך,  ישראכרט"
    private val bakery = "שלום,\nבכרטיסך המסתיים ב- 3239, אושרה עסקה ב-20/12 בסך 41.00 ש\"ח בכרמי הנדיב.\nלמידע נוסף באפליקציה ובאתר: https://isracard.onelink.me/bajD/cvkxkhfb.\nלשירותך,  ישראכרט"

    private fun shell(cmd: String) { inst.uiAutomation.executeShellCommand(cmd).close(); Thread.sleep(1200) }
    private fun shot(n: String) {
        compose.waitForIdle(); Thread.sleep(500)
        val dir = File(inst.targetContext.getExternalFilesDir(null), "screens").apply { mkdirs() }
        inst.uiAutomation.takeScreenshot()?.let { b -> File(dir, "v28_$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) } }
    }
    private fun go(r: String) { MainActivity.pendingRoute.value = r; compose.waitForIdle(); Thread.sleep(1000) }
    private fun has(t: String) = compose.onAllNodesWithTag(t, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Before fun setUp() = runBlocking<Unit> {
        MainActivity.pendingRoute.value = null; MainActivity.focus.value = null
        c.settings.setOnboardingDone(true); c.settings.setLastSeenVersion(BuildConfig.VERSION_NAME); c.settings.setUpdateChecks(false)
        c.settings.setAppLock(false); c.settings.setSecureScreens(false)
        com.rimon.smartfamily.security.Sensitive.allowCaptureForTests = true
        if (c.db.families().all().none { it.deletedAt == null }) c.settings.setActiveFamily(c.families.createFamily("משפחת בדיקה", AppModule.entries.toSet()).id)
        fam = c.settings.current().activeFamilyId; me = c.settings.current().userId
        CardSpend.setEnabled(ctx, true); CardSpend.load(ctx)
        CardSpend.saveCards(ctx, listOf(CardInfo("3239", "ישראכרט", 10))); CardSpend.saveRules(ctx, emptyList()); CardSpend.saveAliases(ctx, emptyList())
        CardSpend.pending.value.forEach { CardSpend.reject(ctx, it.id) }; CardSpend.clearRejected(ctx)
    }

    // ------------------------------------------------------------------ reminders
    @Test fun hebrewBirthdayIsRemindedOnce() = runBlocking {
        val today = LocalDate.now(il)
        // the day in Israel, also when the emulator (UTC) is still on the day before
        val h = Zmanim.toHebrew(Date.from(today.atTime(12, 0).atZone(il).toInstant()), false)
        c.db.familyDates().upsert(FamilyDateEntity(id = "v28-heb", familyId = fam, title = "יום הולדת בדיקה", hebrewDay = h.day, hebrewMonth = h.month, hebrewYear = h.year - 10,
            gregorian = today.minusYears(10).minusDays(40).toString(), drive = "BOTH", remindDays = "0"))
        try {
            val ten = today.atTime(10, 0).atZone(il).toInstant().toEpochMilli()
            suspend fun keys() = Reminders.collect(ctx, ten).map { it.key }.filter { it.startsWith("date:v28-heb") }
            val a = keys(); Thread.sleep(1300); val b = keys()
            assertEquals(listOf("date:v28-heb:$today:0"), a)
            assertEquals("the same reminder in the next check", a, b)
            // the real path, when it may show now (not on Shabbat, after 9:00)
            val first = Reminders.check(ctx); val second = Reminders.check(ctx)
            assertTrue("shown again: $second (first: $first)", second.isEmpty())
        } finally { c.homeLife.deleteDate("v28-heb") }
    }

    /** Two notifications of the same area, one right after the other: the second one was lost and stayed waiting for ever. */
    @Test fun theSameScreenAskedTwiceInARow() {
        androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java).use {
            Thread.sleep(3000)
            repeat(5) { round ->
                val again = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main.immediate).let { sc -> sc.launch {
                    MainActivity.pendingRoute.value = "calendar"
                    MainActivity.pendingRoute.first { v -> v == null }; MainActivity.pendingRoute.value = "calendar"   // at the very moment the first was taken
                } }
                val end = System.currentTimeMillis() + 5000
                while (System.currentTimeMillis() < end && !(again.isCompleted && MainActivity.pendingRoute.value == null)) Thread.sleep(50)
                assertTrue("round $round: the second request was not taken", again.isCompleted && MainActivity.pendingRoute.value == null)
            }
        }
    }

    @Test fun shownRemindersAreForgottenOnlyByAge() {
        val p = ctx.getSharedPreferences("v28_log", 0); p.edit().clear().putStringSet("keys", setOf("old")).commit()
        val l = SentLog.load(p, "keys"); assertTrue("old" in l)
        repeat(900) { l += "k$it" }; l.save()
        val again = SentLog.load(p, "keys"); assertTrue("old" in again); assertTrue((0 until 900).all { "k$it" in again })
    }

    @Test fun allDayEventsRemindInTheMorning() {
        val d = LocalDate.of(2026, 12, 23).atStartOfDay(il).toInstant().toEpochMilli(); val h = 3_600_000L
        assertEquals(d + 8 * h, Reminders.window(d, true, 60)!!.first)
        assertEquals(d - 4 * h, Reminders.window(d, true, 1440)!!.first)
        assertEquals(d - h / 4, Reminders.window(d, false, 15)!!.first)
        assertNull(Reminders.window(d, false, 0))
    }

    @Test fun calendarEventsDeletedHereStayDeletedAndRepeatsEnd() = runBlocking {
        val text = "BEGIN:VCALENDAR\r\nBEGIN:VTIMEZONE\r\nTZID:Asia/Jerusalem\r\nEND:VTIMEZONE\r\nBEGIN:VEVENT\r\nDTSTART:20261201T080000Z\r\nDTEND:20261201T090000Z\r\nSUMMARY:v28 ישיבה\r\nDESCRIPTION:תיאור\r\nRRULE:FREQ=WEEKLY;UNTIL=20261209T080000Z\r\n" +
            "BEGIN:VALARM\r\nDESCRIPTION:This is an event reminder\r\nEND:VALARM\r\nEND:VEVENT\r\nBEGIN:VEVENT\r\nDTSTART:20261203T080000Z\r\nDTEND:20261203T090000Z\r\nSUMMARY:v28 חוג\r\nRRULE:FREQ=WEEKLY;COUNT=3\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
        val parsed = Ics.parse(text)
        assertEquals(listOf("v28 ישיבה", "v28 חוג"), parsed.map { it.title }); assertEquals("תיאור", parsed[0].note)
        c.db.events().fromCalendars(fam).filter { it.title.startsWith("v28") }.forEach { c.db.events().upsert(it.copy(title = "x" + it.id)) }
        assertEquals(2, IcsSubscriptions.merge(c, fam, me, parsed))
        val mine = c.homeLife.allEventsForReminders().filter { it.title.startsWith("v28") }
        val from = LocalDate.of(2026, 12, 1).atStartOfDay(il).toInstant().toEpochMilli()
        assertEquals("2 meetings and 3 lessons", 5, c.homeLife.expand(mine, from, from + 90L * 86_400_000L).size)
        mine.forEach { c.homeLife.deleteEvent(it.id) }
        assertEquals("deleted events came back", 0, IcsSubscriptions.merge(c, fam, me, parsed))
    }

    @Test fun monthlyEventOnThe31st() {
        val start = LocalDate.of(2027, 1, 31).atTime(10, 0).atZone(il).toInstant().toEpochMilli()
        val e = EventEntity(id = "x", familyId = fam, title = "t", startAt = start, endAt = start + 1000, recurrence = "MONTHLY", ownerId = me)
        val days = c.homeLife.expand(listOf(e), start, start + 100L * 86_400_000L).map { it.start.toInstant().atZone(il).toLocalDate().toString() }
        assertEquals(listOf("2027-01-31", "2027-02-28", "2027-03-31", "2027-04-30"), days)
    }

    // ------------------------------------------------------------------ money
    @Test fun billIsWrittenOnce() = runBlocking {
        val t = LocalDate.now()
        val p = RecurringPaymentEntity(id = "v28-bill", familyId = fam, title = "ועד בית בדיקה", amount = 250.0, nextDate = t.toString(), createdBy = me)
        c.db.recurringPayments().upsert(p)
        assertNull(Bills.already(ctx, p, 250.0))
        val done = Bills.pay(ctx, p, 250.0, true)
        assertEquals(t.plusMonths(1).toString(), c.db.recurringPayments().get(p.id)!!.nextDate)
        assertNotNull(Bills.already(ctx, p, 250.0))
        Bills.undo(ctx, done)
        assertEquals(t.toString(), c.db.recurringPayments().get(p.id)!!.nextDate); assertNull(Bills.already(ctx, p, 250.0))
        c.db.recurringPayments().upsert(p.copy(deletedAt = 1L))
    }

    @Test fun fixedEntryOnlyInItsMonths() = runBlocking {
        val noon = LocalDate.of(2026, 3, 10).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        c.db.budgetEntrys().upsert(BudgetEntryEntity(id = "v28-fixed", familyId = fam, amount = 10.0, date = noon, monthly = true, untilMonth = "2026-05", createdBy = me))
        suspend fun inMonth(m: Int) = c.extras.month(fam, 2026, m - 1).first().any { it.id == "v28-fixed" }
        assertFalse(inMonth(2)); assertTrue(inMonth(3)); assertTrue(inMonth(5)); assertFalse(inMonth(6))
        c.db.budgetEntrys().upsert(c.db.budgetEntrys().get("v28-fixed")!!.copy(deletedAt = 1L))
    }

    @Test fun installmentsAndDeletedEntriesInTheCycle() = runBlocking {
        val now = System.currentTimeMillis()
        val before = CardSpend.cycles().first().sum
        assertTrue(CardSpend.offer(ctx, "כאל: בוצעה עסקה בכרטיסך המסתיים ב 3239 בבית העסק איקאה בסכום 1,200 ש\"ח ב-12 תשלומים", "Cal", now))
        val ids = CardSpend.approve(ctx, CardSpend.pending.value.first { it.merchant == "איקאה" }.id)
        assertEquals(12, ids.size); assertEquals(100.0, CardSpend.cycles().first().sum - before, 0.01)
        ids.forEach { id -> c.db.budgetEntrys().upsert(c.db.budgetEntrys().get(id)!!.copy(deletedAt = now)) }
        CardSpend.refreshDeleted(ctx)
        assertEquals(before, CardSpend.cycles().first().sum, 0.01)
    }

    /** The two messages as received, through the same path as a real SMS, and then on the screens. */
    @Test fun messagesNamesAndScreens() {
        runBlocking {
            c.settings.setThemeMode(ThemeMode.LIGHT)
            assertTrue(CardSpend.offer(ctx, shein, "Isracard", System.currentTimeMillis()))
            val s = CardSpend.pending.value.single(); assertEquals("SHEIN", s.merchant); assertEquals("3239", s.last4)
            assertTrue(CardSpend.offer(ctx, bakery, "Isracard", System.currentTimeMillis()))
            assertTrue(CardSpend.pending.value.any { it.merchant == "כרמי הנדיב" })
        }
        ActivityScenario.launch(MainActivity::class.java).use { sc ->
            compose.waitUntil(20_000) { has("area_home") }
            go("budget"); compose.waitUntil(8_000) { has("cs_section") }; shot("1_waiting")
            // a fixed name from the charge itself
            val i = CardSpend.pending.value.filter { it.familyId.isBlank() || it.familyId == fam }.indexOfFirst { it.merchant == "כרמי הנדיב" }
            compose.onAllNodesWithTag("cs_alias")[i].performScrollTo().performClick()
            compose.waitUntil(5_000) { has("al_dialog") }
            compose.onNodeWithTag("al_name").performTextInput("מאפיית שיבולת השרון"); shot("2_fixed_name")
            compose.onNodeWithTag("al_save").performClick()
            compose.waitUntil(5_000) { CardSpend.pending.value.any { it.merchant == "מאפיית שיבולת השרון" } }; shot("3_renamed")
            // the next message gets the name by itself
            runBlocking {
                CardSpend.pending.value.first { it.merchant == "מאפיית שיבולת השרון" }.let { CardSpend.approve(ctx, it.id) }
                assertTrue(CardSpend.offer(ctx, bakery.replace("41.00", "52.00"), "Isracard", System.currentTimeMillis()))
                val n = CardSpend.pending.value.first { it.amount == 52.0 }; assertEquals("מאפיית שיבולת השרון", n.merchant); assertEquals("food.bakery", n.category)
            }
            // four groups; cards & rules with the names, and the recognition check
            for (g in listOf("budget", "analysis", "bills", "planned")) assertTrue("grp_$g", has("grp_$g"))
            go("finance/cards"); compose.waitUntil(5_000) { has("fin_cards") }; shot("4_cards_names")
            compose.onAllNodesWithTag("rt_open").onFirst().performScrollTo().performClick(); compose.waitUntil(5_000) { has("rt_dialog") }
            compose.onNodeWithTag("rt_text").performTextInput(shein); inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK); shot("5_recognition")
            compose.onNodeWithText("SHEIN").assertExists()
            // 2.8: turning the phone keeps what was typed
            sc.onActivity { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }; Thread.sleep(2500)
            assertTrue("the open form was lost on rotation", has("rt_dialog")); compose.onNodeWithText("SHEIN").assertExists(); shot("6_rotated")
            sc.onActivity { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }; Thread.sleep(2500)
            compose.onNodeWithText(ctx.getString(R.string.close)).performClick()
            // a bill opened from its reminder
            runBlocking { c.db.recurringPayments().upsert(RecurringPaymentEntity(id = "v28-ui", familyId = fam, title = "חשמל", amount = 430.0, nextDate = LocalDate.now().minusDays(2).toString(), createdBy = me)) }
            go("money/0"); shot("7_bills")
            MainActivity.focus.value = "bill:v28-ui"; compose.waitUntil(5_000) { MainActivity.focus.value == null }; shot("8_bill_paid")
            compose.onNodeWithText(ctx.getString(R.string.bill_record)).assertExists()
            backOnDialog(); compose.waitUntil(5_000) { !has("dialog_title") }
            MainActivity.focus.value = "day:" + LocalDate.now(il); go("calendar")
            runCatching { compose.waitUntil(15_000) { MainActivity.focus.value == null } }.onFailure { shot("9_fail"); throw AssertionError("route=${MainActivity.pendingRoute.value} focus=${MainActivity.focus.value} state=${sc.state} dialog=${has("dialog_title")} money=${has("area_money")} calendar=${has("area_calendar")}") }
            shot("9_day_from_reminder")
            inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            go("settings"); runCatching { compose.onNodeWithTag("rem_home").performScrollTo() }; shot("10_reminder_switches")
            compose.onNodeWithTag("rem_home").assertIsDisplayed()
        }
        runBlocking { c.db.recurringPayments().get("v28-ui")?.let { c.db.recurringPayments().upsert(it.copy(deletedAt = 1L)) } }
    }

    /** The clock must be readable when the app's theme differs from the phone's. */
    @Test fun clockIsReadableInEveryTheme() {
        try {
            for (night in listOf(true, false)) {
                shell("cmd uimode night " + if (night) "yes" else "no")
                for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
                    runBlocking { c.settings.setThemeMode(mode) }
                    ActivityScenario.launch(MainActivity::class.java).use { sc ->
                        compose.waitUntil(20_000) { has("area_home") }; Thread.sleep(1200)
                        shot("bars_phone_${if (night) "dark" else "light"}_app_$mode")
                        sc.onActivity { a ->
                            val w = WindowInsetsControllerCompat(a.window, a.window.decorView)
                            assertEquals("clock: phone night=$night, app=$mode", mode == ThemeMode.LIGHT, w.isAppearanceLightStatusBars)
                            assertEquals("buttons: phone night=$night, app=$mode", mode == ThemeMode.LIGHT, w.isAppearanceLightNavigationBars)
                        }
                    }
                }
            }
        } finally { shell("cmd uimode night no"); runBlocking { c.settings.setThemeMode(ThemeMode.SYSTEM) } }
    }
}
