package com.rimon.smartfamily

import android.graphics.Bitmap
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rimon.smartfamily.data.db.BudgetEntryEntity
import com.rimon.smartfamily.model.AppModule
import com.rimon.smartfamily.model.ItemDraft
import com.rimon.smartfamily.parcels.ParcelInbox
import com.rimon.smartfamily.parcels.SmsCatchUp
import com.rimon.smartfamily.smart.CardFile
import com.rimon.smartfamily.smart.CardSpend
import com.rimon.smartfamily.smart.Cities
import com.rimon.smartfamily.smart.FinanceReminders
import com.rimon.smartfamily.smart.ShopPlace
import com.rimon.smartfamily.smart.ShopPlaces
import com.rimon.smartfamily.smart.WeekSummary
import com.rimon.smartfamily.smart.Zmanim
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class V31Test {
    @get:Rule val compose = createEmptyComposeRule()
    @get:Rule val perm: androidx.test.rule.GrantPermissionRule = androidx.test.rule.GrantPermissionRule.grant(android.Manifest.permission.POST_NOTIFICATIONS)
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val c get() = (ctx as SmartFamilyApp).container
    private lateinit var fam: String
    private lateinit var me: String

    @Before fun setUp() = runBlocking<Unit> {
        MainActivity.pendingRoute.value = null; MainActivity.focus.value = null
        c.settings.setOnboardingDone(true); c.settings.setLastSeenVersion(BuildConfig.VERSION_NAME); c.settings.setUpdateChecks(false); c.settings.setAppLock(false)
        if (c.db.families().all().none { it.deletedAt == null }) c.settings.setActiveFamily(c.families.createFamily("משפחת בדיקה", AppModule.entries.toSet()).id)
        fam = c.settings.current().activeFamilyId; me = c.settings.current().userId
    }
    private suspend fun drop(vararg note: String) = c.db.budgetEntrys().allForFamily(fam).filter { e -> note.any { e.note.startsWith(it) } }.forEach { c.db.budgetEntrys().upsert(it.copy(deletedAt = 1L)) }

    /** The file adds only what is missing, once; Undo takes it back; the SMS of the same purchase stops waiting. */
    @Test fun a1_cardFile() = runBlocking {
        CardSpend.setEnabled(ctx, true); CardSpend.saveCards(ctx, emptyList()); CardSpend.saveRules(ctx, emptyList()); CardSpend.saveAliases(ctx, emptyList())
        val today = LocalDate.now(); val now = System.currentTimeMillis(); val f = "%02d/%02d/%d".format(today.dayOfMonth, today.monthValue, today.year)
        c.db.budgetEntrys().upsert(BudgetEntryEntity(id = "v31-known", familyId = fam, amount = 77.71, note = "v31 ידוע", date = now, createdBy = me))
        CardSpend.offer(ctx, "כאל: בוצעה עסקה בכרטיסך המסתיים ב 3239 בבית העסק v31 ממתין בסכום 88.82 ש\"ח", "Cal", now)
        val file = "תאריך עסקה,שם בית העסק,סכום חיוב\n$f,v31 ידוע,77.71\n$f,v31 ממתין,88.82\n$f,v31 סופר פארם,99.93\n".toByteArray()
        val m = CardFile.compare(ctx, fam, CardFile.parse(file))
        assertEquals(listOf(true, false, false), m.map { it.known })
        val ids = CardFile.add(ctx, fam, m.filter { !it.known })
        assertEquals(2, ids.size); assertEquals("health.pharm", c.db.budgetEntrys().get(ids[1])!!.category)
        assertTrue("the SMS still waits", CardSpend.pending.value.none { it.amount == 88.82 })
        assertTrue("the same file twice", CardFile.compare(ctx, fam, CardFile.parse(file)).all { it.known })
        CardFile.undo(ctx, ids); assertTrue(c.db.budgetEntrys().allForFamily(fam).none { it.id in ids })
        drop("v31")
    }

    /** A message the phone held back is read later, one that came in time is not read twice. */
    @Test fun a2_messagesThatWereHeldBack() = runBlocking {
        CardSpend.setEnabled(ctx, true); val was = ParcelInbox.smsOn(ctx); ParcelInbox.setSmsOn(ctx, true)
        ctx.getSharedPreferences("sf_sms", 0).edit().clear().commit()
        val now = System.currentTimeMillis(); val h = 3_600_000L
        val live = "כאל: בוצעה עסקה בכרטיסך המסתיים ב 3239 בבית העסק v31 בזמן בסכום 41.11 ש\"ח"; val late = "כאל: בוצעה עסקה בכרטיסך המסתיים ב 3239 בבית העסק v31 באיחור בסכום 42.22 ש\"ח"
        val box = listOf(Triple("Cal", live, now - 2 * h), Triple("Cal", late, now - h), Triple("friend", "מה נשמע?", now - h))
        assertEquals("the first time only sets the start", 0, SmsCatchUp.run(ctx, now = now - 5 * h) { box })
        SmsCatchUp.mark(ctx, live)
        assertEquals(1, SmsCatchUp.run(ctx, now = now) { box }); assertEquals(0, SmsCatchUp.run(ctx, force = true, now = now + 3 * h) { box })
        val waiting = CardSpend.pending.value.filter { it.amount in setOf(41.11, 42.22) }
        waiting.forEach { CardSpend.reject(ctx, it.id); CardSpend.forget(ctx, it.id) }; ParcelInbox.setSmsOn(ctx, was)
        assertEquals(listOf(42.22), waiting.map { it.amount })
    }

    /** Arriving at a saved shop shows what is missing, once. */
    @Test fun a3_atTheShop() = runBlocking {
        val l = c.shopping.createList(fam, "v31", me); c.shopping.addItems(l.id, listOf(ItemDraft("חלב v31")), me)
        c.crypto.put(ShopPlaces.KEY, Json.encodeToString(ListSerializer(ShopPlace.serializer()), listOf(ShopPlace("s1", "הסופר", 31.7, 35.2))))
        ctx.getSharedPreferences("sf_shops", 0).edit().clear().commit()
        val holy = Zmanim.isHolyTime(Cities.byKey(c.settings.current().zmanimCity))
        val text = ShopPlaces.arrived(ctx, "s1")
        if (!holy) assertTrue(text!!.contains("חלב v31")) else assertNull(text)
        assertNull("again after a minute", ShopPlaces.arrived(ctx, "s1")); assertNull(ShopPlaces.arrived(ctx, "unknown"))
        c.shopping.deleteList(l.id); c.crypto.put(ShopPlaces.KEY, null); ShopPlaces.load(ctx); Unit
    }

    /** What was on the lists twice is "regular"; a spoken sentence goes to the list used last. */
    @Test fun a4_regularsAndVoice() = runBlocking {
        val l = c.shopping.createList(fam, "v31 רגילים", me)
        repeat(3) { c.shopping.addItems(l.id, listOf(ItemDraft("במבה v31")), me); c.shopping.deleteItem(c.db.listItems().forList(l.id).first { it.name == "במבה v31" }.id) }
        c.shopping.addItems(l.id, listOf(ItemDraft("פעם אחת v31")), me)
        val r = c.shopping.observeRegulars(fam).first()
        assertEquals(3, r.first { it.name == "במבה v31" }.times); assertTrue(r.none { it.name == "פעם אחת v31" })
        assertEquals(l.id, c.shopping.defaultList(fam, "x", me)); c.shopping.deleteList(l.id)
    }

    @Test fun a5_weekText() = runBlocking {
        val today = LocalDate.now(); val e = listOf(com.rimon.smartfamily.smart.Finance.Entry(500.0, "food", "סופר", today, false), com.rimon.smartfamily.smart.Finance.Entry(200.0, "food", "סופר", today.minusWeeks(1), false))
        val t = FinanceReminders.weekText(ctx, c, fam, e, WeekSummary.of(e, today)!!, today)
        assertTrue(t, t.contains("₪300") && t.contains("₪200") && t.contains(ctx.getString(R.string.bcat_food)))
    }

    private fun has(t: String) = runCatching { compose.onAllNodesWithTag(t, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)
    private fun go(r: String) { MainActivity.pendingRoute.value = r; compose.waitForIdle(); Thread.sleep(1200) }
    private fun shot(n: String) {
        compose.waitForIdle(); Thread.sleep(700)
        val dir = File(ctx.getExternalFilesDir(null), "screens").apply { mkdirs() }
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { b -> File(dir, "v31_$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) } }
    }

    @Test fun b1_screens() {
        com.rimon.smartfamily.security.Sensitive.allowCaptureForTests = true
        val now = System.currentTimeMillis(); val day = 86_400_000L; var list = ""
        runBlocking {
            c.settings.setSecureScreens(false)
            suspend fun e(id: String, a: Double, note: String, cat: String, at: Long) = c.db.budgetEntrys().upsert(BudgetEntryEntity(id = "v31-$id", familyId = fam, amount = a, category = cat, note = note, date = at, createdBy = me))
            e("o1", 9_120.0, "v31 חנות לא מוכרת", "other", now); e("o2", 45.0, "v31 חנות לא מוכרת", "other", now - day)
            e("s1", 39.9, "v31 מנוי סרטים", "subscriptions", now - 62 * day); e("s2", 39.9, "v31 מנוי סרטים", "subscriptions", now - 31 * day); e("s3", 49.9, "v31 מנוי סרטים", "subscriptions", now)
            list = c.shopping.createList(fam, "v31 מסך", me).id
            for (n in listOf("חלב", "לחם", "ביצים", "קוטג׳")) repeat(2) { c.shopping.addItems(list, listOf(ItemDraft("$n v31")), me); c.shopping.deleteItem(c.db.listItems().forList(list).first { it.name == "$n v31" }.id) }
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                compose.waitUntil(20_000) { has("screen_now") }
                go("budget"); compose.waitUntil(10_000) { has("sort_other") }
                compose.onNodeWithTag("sort_other").performScrollTo().performClick(); compose.waitUntil(5_000) { has("so_next") }; shot("1_sort")
                compose.onNodeWithTag("dialog_title", useUnmergedTree = true).assertExists()
                compose.onAllNodes(androidx.compose.ui.test.hasText(ctx.getString(R.string.bcat_fun))).onFirst().performScrollTo().performClick()
                compose.onNodeWithTag("so_next").performClick()
                compose.waitUntil(8_000) { runBlocking { c.db.budgetEntrys().get("v31-o1")!!.category == "fun" && c.db.budgetEntrys().get("v31-o2")!!.category == "fun" } }
                if (has("dialog_title")) { backOnDialog(); compose.waitUntil(5_000) { !has("dialog_title") } }
                go("finance/analysis"); compose.waitUntil(8_000) { has("an_odd") }; shot("2_odd")
                go("finance/cards"); compose.waitUntil(8_000) { has("im_open") }; shot("3_cards")
                go("shopping/list/$list"); compose.waitUntil(8_000) { has("rg_open") }; compose.onNodeWithTag("rg_open").performClick()
                compose.waitUntil(5_000) { has("rg_add") }; shot("4_regulars"); compose.onNodeWithTag("rg_add").performClick()
                compose.waitUntil(8_000) { runBlocking { c.db.listItems().forList(list).size >= 4 } }; shot("5_list")
                go("health"); Thread.sleep(1500); shot("6_health")
            }
        } finally { runBlocking { drop("v31"); c.shopping.deleteList(list) } }
    }
}
