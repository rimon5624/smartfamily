package com.rimon.smartfamily

import android.graphics.Bitmap
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.rimon.smartfamily.data.db.ApplianceEntity
import com.rimon.smartfamily.data.db.TreePersonEntity
import com.rimon.smartfamily.model.AppModule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** 2.2: the new screens (wizards, tree, dryer, keyboard over a bottom field), in Hebrew, with screenshots for review. */
@RunWith(AndroidJUnit4::class)
class NewScreensWalkthroughTest {
    @get:Rule val compose = createEmptyComposeRule()
    @get:Rule val notifications: GrantPermissionRule = GrantPermissionRule.grant(android.Manifest.permission.POST_NOTIFICATIONS)
    private val target get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val c get() = (target.applicationContext as SmartFamilyApp).container
    private val shots by lazy { File(target.getExternalFilesDir(null), "screens").apply { mkdirs() } }
    private lateinit var fam: String

    @Before fun setUp() = runBlocking<Unit> {
        c.settings.setOnboardingDone(true); c.settings.setLastSeenVersion(BuildConfig.VERSION_NAME); c.settings.setUpdateChecks(false)
        c.settings.setAppLock(false); c.settings.setSecureScreens(false)
        com.rimon.smartfamily.security.Sensitive.allowCaptureForTests = true
        if (c.db.families().all().none { it.deletedAt == null }) c.settings.setActiveFamily(c.families.createFamily("משפחת בדיקה", AppModule.entries.toSet()).id)
        fam = c.settings.current().activeFamilyId
        val me = c.settings.current().userId
        // a three-generation tree
        if (c.db.treePersons().observeForFamily(fam).first().isEmpty()) {
            fun p(id: String, name: String, parents: String = "", spouse: String = "", birth: String = "", member: String = "") =
                TreePersonEntity(id = id, familyId = fam, name = name, parents = parents, spouse = spouse, birth = birth, memberId = member)
            listOf(
                p("g1", "סבא שרול", spouse = "g2", birth = "1956-03-01"), p("g2", "סבתא אפרת", spouse = "g1", birth = "1958-07-11"),
                p("c1", "אביתר", "g1,g2", spouse = "c2", birth = "1988-01-20", member = me), p("c2", "בתיה", spouse = "c1", birth = "1990-02-02"),
                p("c3", "אח", "g1,g2", birth = "1992-05-05"),
                p("k1", "הדס", "c1,c2", birth = "2016-09-09"), p("k2", "צור", "c1,c2", birth = "2019-11-11"),
            ).forEach { c.db.treePersons().upsert(it) }
        }
        if (c.db.appliances().observeSorted(fam).first().none { it.type == "dryer" })
            c.db.appliances().upsert(ApplianceEntity(id = "dryer-test", familyId = fam, type = "dryer", name = "מייבש", brand = "Samsung", model = "DV90", createdBy = me))
    }

    private fun shot(name: String) {
        compose.waitForIdle(); Thread.sleep(1200)
        val bmp = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        File(shots, "n_$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }
    private fun go(route: String) { MainActivity.pendingRoute.value = route; compose.waitForIdle(); Thread.sleep(600) }
    private fun hasTag(t: String) = compose.onAllNodesWithTag(t, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun hasText(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun str(id: Int) = target.getString(id)

    companion object {
        /** A real message (Cheetah, Dec 2026). */
        const val CHEETAH = "שלום בתיה רימון, איזה כיף :), משלוח 104722584 מהודולה עיצוב אופנה ב ממתין ב החמניה,שד' רוטשילד 6 קרית מלאכי. לשעות פתיחה ,פרטים ואישור איסוף לחץ כאן https://u.cheetahint.com/9yz509j מומלץ לאסוף תוך 3 ימי עסקים. תודה - צ'יטה . *אין להשיב להודעה זו*"
    }

    @Test fun newScreens() {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(15_000) { hasTag("area_home") }
            shot("01_start_home")
            go("ai"); compose.waitUntil(5_000) { hasTag("ai_status") }; shot("02_ai_wizard")
            go("notify_check"); compose.waitUntil(5_000) { hasTag("nc_summary") }; shot("03_notify_check")
            go("transcription"); shot("04_transcription")
            go("smarthome"); shot("05_smarthome")
            go("cloud"); shot("06_cloud")
            go("backup"); shot("07_backup")
            go("prices"); compose.waitForIdle()
            if (hasText(str(R.string.prices_stores).substringBefore("%").trim().take(6))) runCatching {
                compose.onAllNodesWithText(str(R.string.prices_stores).substringBefore("(").substringBefore("%").trim(), substring = true).onFirst().performClick()
            }
            shot("08_prices_stores")
            go("family"); compose.waitUntil(8_000) { hasTag("tree_graph") }; shot("09_tree")
            // 2.3 parcels: one confirmed parcel, one unsure message and one scam, then the safety screen for a link
            runBlocking {
                val ctx = target.applicationContext
                if (c.db.parcels().observeSorted(fam).first().isEmpty()) {
                    com.rimon.smartfamily.parcels.ParcelInbox.add(ctx, fam, com.rimon.smartfamily.parcels.ParcelDetails(
                        store = "AliExpress", carrier = "israel_post", place = "סניף דואר הרצל", address = "הרצל 12, קריית מלאכי",
                        code = "4821", recipient = "בתיה", tracking = "RR123456789IL", deadline = "20/12"), "SMS", "NONE", announce = false)
                    com.rimon.smartfamily.parcels.ParcelInbox.process(ctx, "החבילה שלך ממתינה לאיסוף בנקודת איסוף חנות הספרים. לפרטים: https://shop-orders.example.co.il/p/77", "Shop", "WHATSAPP")
                    com.rimon.smartfamily.parcels.ParcelInbox.process(ctx, "דואר ישראל: החבילה שלך ממתינה לאיסוף. יש לשלם 3.90 ₪ דמי משלוח: https://israelpost-delivery.xyz/pay", "IsraelPost", "SMS")
                    // 2.4: a real Cheetah message (link site not confirmed → "To check", with the details found) and an HFD-style parcel
                    com.rimon.smartfamily.parcels.ParcelInbox.process(ctx, CHEETAH, "Cheetah", "SMS")
                    val hfd = "היי משה, החבילה שלך מ-KSP הגיעה לנקודת האיסוף סופר יודה, הרצל 5 אשדוד. מספר משלוח 5512339870. קוד לאיסוף 2291. ניתן לאסוף תוך 1 ימי עסקים. לפרטים https://www.hfd.co.il"
                    com.rimon.smartfamily.parcels.ParcelInbox.add(ctx, fam, com.rimon.smartfamily.parcels.ParcelParser.parse(hfd, "HFD").details, "SMS", "SAFE", announce = false)
                }
            }
            go("parcels"); compose.waitUntil(8_000) { hasTag("pc_list") }; shot("13_parcels")
            runCatching { repeat(3) { compose.onNodeWithTag("pc_list").performTouchInput { swipeUp() } } }; shot("14_parcels_scrolled")
            // 2.4: the original message, "remind me" and the reminder settings
            runCatching {
                compose.onNodeWithTag("pc_list").performScrollToNode(hasTestTag("pc_original"))
                compose.onAllNodesWithTag("pc_original")[0].performClick(); compose.waitForIdle(); shot("17_original")
                compose.onAllNodesWithText(str(R.string.close))[0].performClick()
            }
            runCatching {
                compose.onNodeWithTag("pc_list").performScrollToNode(hasTestTag("pc_remind"))
                compose.onAllNodesWithTag("pc_remind")[0].performClick(); compose.waitForIdle(); shot("18_remind")
                compose.onNodeWithTag("pc_rem_tomorrow").performClick(); compose.waitForIdle(); shot("19_reminder_set")
            }
            runCatching {
                compose.onNodeWithTag("pc_rem_open").performClick(); compose.waitForIdle()
                runCatching { compose.onNodeWithTag("pc_rem_daily").performClick() }; shot("20_reminder_settings")
                compose.onAllNodesWithText(str(R.string.close))[0].performClick()
            }
            go("parcels_setup"); compose.waitUntil(5_000) { hasTag("pc_setup_screen") }; shot("15_parcels_setup")
            runCatching { compose.onNodeWithTag("pc_setup_screen").performTouchInput { swipeUp(); swipeUp() } }; shot("21_setup_reminders")

            // 2.5: system health, card charges on the budget screen, several actions in one sentence
            go("health"); runCatching { compose.waitUntil(5_000) { hasTag("health_screen") } }; Thread.sleep(1500); shot("22_health")
            runCatching { compose.onNodeWithTag("health_screen").performTouchInput { swipeUp() } }; shot("23_health_more")
            runBlocking {
                val ctx = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
                com.rimon.smartfamily.smart.CardSpend.setEnabled(ctx, true)
                com.rimon.smartfamily.smart.CardSpend.offer(ctx, "ישראכרט: אושרה עסקה בכרטיס המסתיים ב-1234 בסך 45.90 ש\"ח בשופרסל דיל קרית מלאכי.", "Isracard", System.currentTimeMillis())
            }
            go("budget"); Thread.sleep(1200); shot("24_budget_card_charges")
            // 2.6: money tools with sample data (written by me, not real figures)
            runBlocking {
                val me = c.settings.current().userId
                val z = java.time.ZoneId.systemDefault()
                val today = java.time.LocalDate.now(z)
                fun at(m: Long, d: Int) = today.minusMonths(m).withDayOfMonth(d.coerceAtMost(today.minusMonths(m).lengthOfMonth())).atTime(12, 0).atZone(z).toInstant().toEpochMilli()
                if (c.db.budgetEntrys().allForFamily(fam).none { it.id.startsWith("t26-") }) {
                    val rows = mutableListOf<com.rimon.smartfamily.data.db.BudgetEntryEntity>()
                    for (m in 0L..3L) {
                        fun e(id: String, a: Double, cat: String, note: String, d: Int, kind: String = "EXPENSE") =
                            com.rimon.smartfamily.data.db.BudgetEntryEntity(id = "t26-$m-$id", familyId = fam, kind = kind, amount = a, category = cat, note = note, date = at(m, d), createdBy = me, payer = me)
                        rows += e("sal", 14200.0, "salary", "משכורת – אביתר", 1, "INCOME")
                        rows += e("sup", if (m == 0L) 2900.0 else 1900.0, "food.super", "שופרסל", 2)
                        rows += e("rest", 380.0, "food.restaurant", "ארומה", 3)
                        rows += e("fuel", 620.0, "car.fuel", "פז", 2)
                        rows += e("nf", 54.9, "subscriptions.streaming", "Netflix", 1)
                        rows += e("don", 300.0, "donations", "צדקה", 1)
                    }
                    rows.forEach { c.db.budgetEntrys().upsert(it) }
                }
                if (c.db.plannedExpenses().observeSorted(fam).first().isEmpty()) {
                    val ym = java.time.YearMonth.from(today).plusMonths(6).toString()
                    c.db.plannedExpenses().upsert(com.rimon.smartfamily.data.db.PlannedExpenseEntity(id = "pl-1", familyId = fam, title = "שיפוץ מטבח", category = "home.renovation", estimate = 45000.0, targetMonth = ym, priority = "MUST", saved = 12000.0, createdBy = me))
                    c.db.plannedExpenses().upsert(com.rimon.smartfamily.data.db.PlannedExpenseEntity(id = "pl-2", familyId = fam, title = "תאורה לסלון", category = "home.lighting", estimate = 3500.0, targetMonth = ym, parentId = "pl-1", createdBy = me))
                    c.db.plannedExpenses().upsert(com.rimon.smartfamily.data.db.PlannedExpenseEntity(id = "pl-3", familyId = fam, title = "טיפול 60,000 לרכב", category = "car.garage", estimate = 1800.0, targetMonth = java.time.YearMonth.from(today).plusMonths(2).toString(), priority = "WANT", createdBy = me))
                }
                if (c.db.mortgageTracks().observeSorted(fam).first().isEmpty()) {
                    c.db.mortgageTracks().upsert(com.rimon.smartfamily.data.db.MortgageTrackEntity(id = "mg-1", familyId = fam, name = "פריים", kind = "PRIME", balance = 420000.0, balanceDate = today.toString(), rate = -0.5, monthsLeft = 240, createdBy = me))
                    c.db.mortgageTracks().upsert(com.rimon.smartfamily.data.db.MortgageTrackEntity(id = "mg-2", familyId = fam, name = "קבועה לא צמודה", kind = "FIXED", balance = 380000.0, balanceDate = today.toString(), rate = 4.6, monthsLeft = 300, createdBy = me))
                }
                if (c.db.incomeSources().observeSorted(fam).first().isEmpty())
                    c.db.incomeSources().upsert(com.rimon.smartfamily.data.db.IncomeSourceEntity(id = "in-1", familyId = fam, title = "משכורת – אביתר", earner = me, expectedNet = 14200.0, payDay = 1, createdBy = me))
                val ctx = target.applicationContext
                com.rimon.smartfamily.smart.CardSpend.saveCards(ctx, listOf(com.rimon.smartfamily.smart.CardInfo("1234", "ישראכרט – אביתר", 10, 15000.0)))
                com.rimon.smartfamily.smart.CardSpend.saveRules(ctx, listOf(com.rimon.smartfamily.smart.CardRule(merchant = "שופרסל", action = "AUTO", category = "food.super")))
            }
            go("finance/analysis"); runCatching { compose.waitUntil(8_000) { hasTag("fin_analysis") } }; shot("26_analysis")
            runCatching { compose.onNodeWithTag("fin_analysis").performTouchInput { swipeUp(); swipeUp() } }; shot("27_analysis_more")
            runCatching { compose.onNodeWithTag("fin_analysis").performTouchInput { swipeUp(); swipeUp(); swipeUp() } }; shot("28_analysis_cashflow")
            go("finance/planned"); shot("29_planned")
            go("finance/mortgage"); Thread.sleep(2500); shot("30_mortgage")
            runCatching { compose.onNodeWithTag("fin_mortgage").performTouchInput { swipeUp(); swipeUp() } }
            runCatching { compose.onNodeWithTag("mg_prepay_amount").performTextInput("100000") }; shot("31_mortgage_prepay")
            runCatching { compose.onNodeWithTag("mg_prepay_amount").performTouchInput { swipeDown(); swipeDown(); swipeDown() } }
            runCatching { compose.onAllNodesWithTag("mg_track")[0].performClick(); compose.waitUntil(5_000) { hasTag("mg_end") }; compose.onNodeWithTag("mg_end").performScrollTo(); shot("35_mortgage_end_month")
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK); Thread.sleep(400) }
            go("finance/income"); shot("32_income")
            go("finance/cards"); shot("33_cards")
            go("budget"); Thread.sleep(800)
            runCatching { compose.onAllNodesWithText(target.getString(R.string.cs_not_mine), substring = true).onFirst().performClick() }
            shot("34_budget_after_reject")
            // 2.7: overall cap, add dialog (scrolled to the bottom), expected one-off income, settings
            runBlocking {
                c.db.budgetLimits().upsert(com.rimon.smartfamily.data.db.BudgetLimitEntity(id = "lim-total", familyId = fam, category = "total", monthly = 6000.0))
                c.db.plannedExpenses().upsert(com.rimon.smartfamily.data.db.PlannedExpenseEntity(id = "pl-in", familyId = fam, title = "החזר מס", category = "refund", estimate = 4200.0,
                    targetMonth = java.time.YearMonth.now().plusMonths(3).toString(), createdBy = c.settings.current().userId))
            }
            go("budget"); Thread.sleep(800); shot("36_budget_total_cap")
            runCatching {
                if (hasTag("budget_fab")) compose.onNodeWithTag("budget_fab").performClick() else compose.onAllNodesWithText(str(R.string.budget_add)).onFirst().performClick()
                compose.waitUntil(5_000) { hasTag("budget_dialog") }
                compose.onAllNodesWithText(target.getString(R.string.budget_income)).onLast().performClick()
                compose.onNodeWithTag("budget_monthly").performScrollTo(); shot("37_budget_add_income_bottom")
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK); Thread.sleep(400) }
            go("finance/income"); runCatching { compose.onNodeWithTag("fin_income").performTouchInput { swipeUp() } }; shot("38_income_types")
            go("finance/planned"); shot("39_planned_with_income")
            go("quickadd"); Thread.sleep(800)
            runCatching {
                compose.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[0].performTextInput("תוסיף חלב וביצים לרשימה ותזכיר לבדיקה מחר ב-8")
                compose.onNodeWithTag("qa_understand").performClick(); Thread.sleep(1500); compose.waitForIdle(); shot("25_quickadd_actions")
                compose.onAllNodesWithText(str(R.string.cancel))[0].performClick()
            }
            go("today"); compose.waitForIdle(); shot("16_today_parcels")
            go("appliance/dryer-test"); compose.waitForIdle()
            runCatching { compose.onAllNodesWithText(str(R.string.apl_tab_wash)).onFirst().performClick() }
            shot("10_dryer")
            // keyboard over the lowest field of a dialog: add appliance → focus the last text field
            go("appliances"); compose.waitUntil(8_000) { hasTag("apl_add_fab") }
            compose.onNodeWithTag("apl_add_fab").performClick()
            compose.waitUntil(5_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodes(hasSetTextAction()).onLast().performClick()
            compose.onAllNodes(hasSetTextAction()).onLast().performTextInput("בדיקה")
            shot("11_keyboard_dialog")
            // chat with the keyboard open
            val chat = runBlocking { c.chat.ensureFamilyChat(fam, c.settings.current().userId, listOf(c.settings.current().userId), "המשפחה") }
            if (chat != null) {
                repeat(2) { InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK); Thread.sleep(400) }
                go("chat/${chat.id}"); compose.waitUntil(8_000) { hasTag("chat_input") }
                compose.onNodeWithTag("chat_input").performClick(); compose.onNodeWithTag("chat_input").performTextInput("שלום")
                shot("12_chat_keyboard")
            }
        }
    }
}
