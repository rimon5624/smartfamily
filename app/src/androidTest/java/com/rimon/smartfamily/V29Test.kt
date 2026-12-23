package com.rimon.smartfamily

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rimon.smartfamily.data.db.BudgetEntryEntity
import com.rimon.smartfamily.data.db.ChoreEntity
import com.rimon.smartfamily.data.db.MortgageTrackEntity
import com.rimon.smartfamily.data.db.RecurringPaymentEntity
import com.rimon.smartfamily.model.AppModule
import com.rimon.smartfamily.smart.Bills
import com.rimon.smartfamily.smart.CardInfo
import com.rimon.smartfamily.smart.CardRule
import com.rimon.smartfamily.smart.CardSpend
import com.rimon.smartfamily.smart.Cities
import com.rimon.smartfamily.smart.MerchantAlias
import com.rimon.smartfamily.smart.ReminderReceiver
import com.rimon.smartfamily.smart.Reminders
import com.rimon.smartfamily.sync.SupabaseApi
import com.rimon.smartfamily.sync.TableSync
import com.rimon.smartfamily.sync.generatedTableSyncs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** 2.9: tests a1–a6 were run on 2.8.0 first, to see that the bugs were real. */
@RunWith(AndroidJUnit4::class)
class V29Test {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val c get() = (ctx as SmartFamilyApp).container
    private val zone = ZoneId.systemDefault()
    private lateinit var fam: String
    private lateinit var me: String

    @Before fun setUp() = runBlocking<Unit> {
        c.settings.setOnboardingDone(true); c.settings.setLastSeenVersion(BuildConfig.VERSION_NAME); c.settings.setUpdateChecks(false); c.settings.setAppLock(false)
        if (c.db.families().all().none { it.deletedAt == null }) c.settings.setActiveFamily(c.families.createFamily("משפחת בדיקה", AppModule.entries.toSet()).id)
        fam = c.settings.current().activeFamilyId; me = c.settings.current().userId
        CardSpend.setEnabled(ctx, true); CardSpend.load(ctx)
    }
    private fun at(d: LocalDate, h: Int = 12) = d.atTime(h, 0).atZone(zone).toInstant().toEpochMilli()

    /** 1. The mortgage of this month is in the budget once its pay day has come. */
    @Test fun a1_mortgageReachesTheBudget() = runBlocking {
        val today = LocalDate.now(zone)
        val t = MortgageTrackEntity(id = "v29-track", familyId = fam, name = "קבועה", kind = "FIXED", balance = 600_000.0, balanceDate = today.minusMonths(2).withDayOfMonth(2).toString(),
            rate = 4.5, monthsLeft = 240, payDay = 1, createdBy = me)
        c.db.mortgageTracks().upsert(t)
        try {
            Reminders.check(ctx)
            suspend fun mine() = c.extras.month(fam, today.year, today.monthValue - 1).first().filter { it.category == "housing.mortgage" }
            assertEquals("the mortgage is not in this month's budget", 1, mine().size)
            Reminders.check(ctx)
            assertEquals("written twice", 1, mine().size)
        } finally {
            c.db.mortgageTracks().upsert(t.copy(deletedAt = 1L))
            c.db.budgetEntrys().allForFamily(fam).filter { it.category == "housing.mortgage" }.forEach { c.db.budgetEntrys().upsert(it.copy(deletedAt = 1L)) }
        }
    }

    /** A server that lets a row be changed on the phone while it is being sent. */
    private inner class SlowServer(val during: suspend () -> Unit, val answer: () -> String) : SupabaseApi(c.crypto, { "https://test.invalid" to "k" }) {
        override suspend fun upsert(table: String, rowsJson: String, onConflict: String) { during() }
        override suspend fun changedSince(table: String, since: Long, limit: Int): String = answer()
    }
    @Suppress("UNCHECKED_CAST")
    private fun budgetSync() = generatedTableSyncs(c.db).first { it.table == "budget_entries" } as TableSync<BudgetEntryEntity>

    /** 2. A change made while the row is on its way to the server survives, and is sent next time. */
    @Test fun a2_changeDuringSyncIsKept() = runBlocking {
        val t = budgetSync(); val dao = c.db.budgetEntrys(); val now = System.currentTimeMillis()
        dao.dirty().map { it.id }.chunked(500).forEach { dao.markClean(it) }
        val sent = BudgetEntryEntity(id = "v29-sync", familyId = fam, amount = 100.0, note = "לפני", date = now, createdBy = me)
        dao.upsert(sent)
        val pulls = c.settings.lastPull("budget_entries")
        var answered = false
        val api = SlowServer({ dao.upsert(sent.copy(amount = 250.0, note = "אחרי", updatedAt = now + 5, dirty = true)) },
            { if (answered) "[]" else { answered = true; c.api.json.encodeToString(ListSerializer(BudgetEntryEntity.serializer()), listOf(sent.copy(updatedAt = now + 9))) } })
        t.push(api); t.pull(api, c.settings)
        c.settings.setLastPull("budget_entries", pulls)
        val got = dao.get("v29-sync")!!
        dao.upsert(got.copy(deletedAt = 1L, dirty = false))
        assertEquals("the older copy came back from the server", 250.0, got.amount, 0.001)
        assertTrue("the change will never be sent", got.dirty)
    }

    /** 3. A receipt that is already in the budget (its id starts with "rc-") and the SMS of the same purchase are one expense. */
    @Test fun a3_receiptAndSmsAreOneExpense() = runBlocking {
        CardSpend.saveCards(ctx, emptyList()); CardSpend.saveRules(ctx, emptyList()); CardSpend.saveAliases(ctx, emptyList())
        val now = System.currentTimeMillis()
        c.db.budgetEntrys().upsert(BudgetEntryEntity(id = "rc-v29", familyId = fam, amount = 187.35, category = "food", note = "רמי לוי", date = now - 3_600_000L, createdBy = me))
        assertTrue(CardSpend.offer(ctx, "כאל: בוצעה עסקה בכרטיסך המסתיים ב 3239 בבית העסק רמי לוי בסכום 187.35 ש\"ח", "Cal", now))
        CardSpend.pending.value.firstOrNull { it.amount == 187.35 }?.let { CardSpend.approve(ctx, it.id) }
        val n = c.db.budgetEntrys().allForFamily(fam).filter { it.amount == 187.35 }
        n.forEach { c.db.budgetEntrys().upsert(it.copy(deletedAt = 1L)) }
        assertEquals("the same purchase was counted twice", 1, n.size)
    }

    /** Presses a button of a reminder and waits until the app has finished handling it. */
    private fun press(action: String, item: Reminders.Item) {
        val done = java.util.concurrent.CountDownLatch(1)
        val end = object : android.content.BroadcastReceiver() { override fun onReceive(c: android.content.Context, i: android.content.Intent) { done.countDown() } }
        ctx.sendOrderedBroadcast(ReminderReceiver.intent(ctx, action, item).addFlags(android.content.Intent.FLAG_RECEIVER_FOREGROUND), null, end, null, 0, null, null)
        assertTrue("the button was not handled", done.await(60, java.util.concurrent.TimeUnit.SECONDS))
    }

    /** The buttons themselves work: a reminder that is still open is marked. */
    @Test fun a7_openButtonsWork() = runBlocking {
        val today = LocalDate.now(Reminders_zone); val now = System.currentTimeMillis()
        val p = RecurringPaymentEntity(id = "v29-bill2", familyId = fam, title = "מים בדיקה", amount = 80.0, nextDate = today.toString(), createdBy = me)
        val ch = ChoreEntity(id = "v29-chore2", familyId = fam, title = "כביסה בדיקה", schedule = "DAILY", points = 5, nextDue = now - 60_000L, createdBy = me)
        c.db.recurringPayments().upsert(p); c.db.chores().upsert(ch)
        val items = Reminders.collect(ctx, today.atTime(10, 0).atZone(Reminders_zone).toInstant().toEpochMilli()) + Reminders.collect(ctx, now)
        press(ReminderReceiver.PAID, items.first { it.id == p.id }); press(ReminderReceiver.DONE, items.first { it.id == ch.id })
        val next = c.db.recurringPayments().get(p.id)!!.nextDate
        val points = c.db.pointsEntrys().all().filter { it.reason == ch.title }.sumOf { it.delta }
        c.db.recurringPayments().upsert(p.copy(deletedAt = 1L)); c.db.chores().upsert(ch.copy(deletedAt = 1L))
        c.db.budgetEntrys().allForFamily(fam).filter { it.note == p.title }.forEach { c.db.budgetEntrys().upsert(it.copy(deletedAt = 1L)) }
        assertEquals(today.plusMonths(1).toString(), next); assertEquals(5, points)
    }

    /** 4a. "Paid" on a notification of a bill that was already paid does not skip a month. */
    @Test fun a4_oldPaidButtonDoesNothing() = runBlocking {
        val today = LocalDate.now(Reminders_zone)
        val p = RecurringPaymentEntity(id = "v29-bill", familyId = fam, title = "גז בדיקה", amount = 90.0, nextDate = today.toString(), createdBy = me)
        c.db.recurringPayments().upsert(p)
        val item = Reminders.collect(ctx, today.atTime(10, 0).atZone(Reminders_zone).toInstant().toEpochMilli()).first { it.id == p.id }
        Bills.pay(ctx, p, 90.0, true)                                             // the other parent
        val next = c.db.recurringPayments().get(p.id)!!.nextDate
        press(ReminderReceiver.PAID, item)
        val after = c.db.recurringPayments().get(p.id)!!
        val entries = c.db.budgetEntrys().allForFamily(fam).filter { it.note == "גז בדיקה" }
        c.db.recurringPayments().upsert(after.copy(deletedAt = 1L)); entries.forEach { c.db.budgetEntrys().upsert(it.copy(deletedAt = 1L)) }
        assertEquals("a month was skipped", next, after.nextDate); assertEquals(1, entries.size)
    }

    /** 4b. "Done" on a notification of a chore that was already done does not give the points again. */
    @Test fun a5_oldDoneButtonDoesNothing() = runBlocking {
        val now = System.currentTimeMillis()
        val ch = ChoreEntity(id = "v29-chore", familyId = fam, title = "כלים בדיקה", schedule = "DAILY", points = 5, nextDue = now - 60_000L, createdBy = me)
        c.db.chores().upsert(ch)
        val item = Reminders.collect(ctx, now).first { it.id == ch.id }
        c.homeLife.complete(ch.id, me, false, Cities.byKey(c.settings.current().zmanimCity))
        press(ReminderReceiver.DONE, item)
        val points = c.db.pointsEntrys().all().filter { it.reason == "כלים בדיקה" && it.deletedAt == null }
        c.db.chores().upsert(ch.copy(deletedAt = 1L))
        assertEquals("points given twice", 5, points.sumOf { it.delta })
    }

    /** 5. Cards, rules, fixed names and learned categories come back from a backup. */
    @Test fun a6_backupHoldsCardsAndNames() = runBlocking {
        CardSpend.saveCards(ctx, listOf(CardInfo("3239", "ישראכרט", 10))); CardSpend.saveRules(ctx, listOf(CardRule(merchant = "איקאה", action = "ASK")))
        CardSpend.saveAliases(ctx, listOf(MerchantAlias(contains = "כרמי הנדיב", name = "מאפיית שיבולת השרון"))); CardSpend.learn(ctx, "חנות בדיקה", "home.diy")
        val f = File(ctx.cacheDir, "v29.sfbackup"); f.delete()
        c.backup.export(Uri.fromFile(f), "password-29", me)
        CardSpend.saveCards(ctx, emptyList()); CardSpend.saveRules(ctx, emptyList()); CardSpend.saveAliases(ctx, emptyList()); CardSpend.learn(ctx, "חנות בדיקה", "other")
        c.backup.restore(c.backup.read(Uri.fromFile(f), "password-29")); f.delete()
        CardSpend.load(ctx)
        val got = listOf(CardSpend.cards.value.map { it.last4 }, CardSpend.rules.value.map { it.merchant }, CardSpend.aliases.value.map { it.name }, listOf(CardSpend.learned(ctx)["חנות בדיקה"]))
        CardSpend.saveCards(ctx, emptyList()); CardSpend.saveRules(ctx, emptyList()); CardSpend.saveAliases(ctx, emptyList())
        assertEquals(listOf(listOf("3239"), listOf("איקאה"), listOf("מאפיית שיבולת השרון"), listOf("home.diy")), got)
    }

    private val Reminders_zone = ZoneId.of("Asia/Jerusalem")
}
