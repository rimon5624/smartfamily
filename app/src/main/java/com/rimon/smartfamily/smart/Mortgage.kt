package com.rimon.smartfamily.smart

import android.content.Context
import com.rimon.smartfamily.R
import com.rimon.smartfamily.SmartFamilyApp
import com.rimon.smartfamily.data.db.BudgetEntryEntity
import com.rimon.smartfamily.data.db.MortgageTrackEntity
import com.rimon.smartfamily.data.db.PlannedExpenseEntity
import com.rimon.smartfamily.data.db.RecurringPaymentEntity
import com.rimon.smartfamily.model.Role
import com.rimon.smartfamily.sync.SyncScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.abs

/** Prime (Bank of Israel rate + 1.5) and the CPI, kept on this phone; free public sources, or typed by hand. */
object Rates {
    private fun prefs(c: Context) = c.getSharedPreferences("sf_finance", Context.MODE_PRIVATE)
    fun prime(c: Context): Double? = prefs(c).getFloat("prime", -1f).takeIf { it >= 0 }?.let { Math.round(it * 1000.0) / 1000.0 }
    fun cpi(c: Context): Double? = prefs(c).getFloat("cpi", -1f).takeIf { it > 0 }?.toDouble()
    fun at(c: Context): Long = prefs(c).getLong("rates_at", 0L)
    fun error(c: Context): String = prefs(c).getString("rates_err", "").orEmpty()
    fun setPrime(c: Context, v: Double) = prefs(c).edit().putFloat("prime", v.toFloat()).putString("rates_err", "").apply()
    fun setCpi(c: Context, v: Double) = prefs(c).edit().putFloat("cpi", v.toFloat()).apply()

    /** At most twice a day (every half hour after a failure). A source that does not answer keeps the last value. */
    suspend fun refresh(c: Context, force: Boolean = false) {
        val wait = if (error(c).isBlank()) 12 * 3_600_000L else 30 * 60_000L
        if (!force && System.currentTimeMillis() - at(c) < wait) return
        var err = ""
        val e = prefs(c).edit()
        withContext(Dispatchers.IO) {
            // 2.9: the bank's own public address first; the statistics server as a second source
            runCatching { Regex("\"currentInterest\"\\s*:\\s*([0-9.]+)").find(get("https://www.boi.org.il/PublicApi/GetInterest"))!!.groupValues[1].toDouble() }
                .recoverCatching {
                    val lines = get("https://edge.boi.gov.il/FusionEdgeServer/sdmx/v2/data/dataflow/BOI.STATISTICS/BR/1.0/MNT_RIB_BOI_D?format=csv&lastNObservations=1").lines().filter { it.isNotBlank() }
                    val head = lines.first().split(',').map { it.trim('"', ' ') }
                    lines.last().split(',').map { it.trim('"', ' ') }[head.indexOf("OBS_VALUE")].toDouble()
                }
                .onSuccess { e.putFloat("prime", (it + 1.5).toFloat()) }.onFailure { err += "BOI " }
            runCatching {
                val js = get("https://api.cbs.gov.il/index/data/price?id=120010&format=json&download=false&last=1")
                val v = Regex("\"currBase\"\\s*:\\s*\\{[^}]*\"value\"\\s*:\\s*([0-9.]+)").find(js)?.groupValues?.get(1)?.toDouble()
                    ?: Regex("\"value\"\\s*:\\s*([0-9.]+)").find(js)!!.groupValues[1].toDouble()
                e.putFloat("cpi", v.toFloat())
            }.onFailure { err += "CBS" }
        }
        e.putLong("rates_at", System.currentTimeMillis()).putString("rates_err", err.trim()).commit()
    }
    private fun get(url: String): String {
        val con = URL(url).openConnection() as HttpURLConnection
        con.connectTimeout = 10_000; con.readTimeout = 15_000
        con.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) SmartFamily")
        con.setRequestProperty("Accept", "text/csv, application/json, */*")
        return try { con.inputStream.bufferedReader().use { it.readText() } } finally { con.disconnect() }
    }
}

/**
 * 2.9: the mortgage in the monthly budget. On the pay day the payment of all tracks is written as one expense
 * ("housing · mortgage"). The entry's id is the same on every phone of the family, so it is written once; an entry
 * that was deleted stays deleted; a payment entered another way (the bill's "Paid", a fixed entry, an SMS) is not added again.
 */
object Mortgage {
    const val CAT = "housing.mortgage"
    private val zone get() = ZoneId.systemDefault()
    private val lock = Mutex()
    fun entryId(familyId: String, ym: YearMonth) = "mortgage|$familyId|$ym"

    /** Whether the payment of a track can be worked out (a prime track needs the prime rate). */
    fun known(t: MortgageTrackEntity, prime: Double?) = t.kind != "PRIME" || prime != null

    /** The track at the end of [on]: prime added, CPI applied, payments since the balance date rolled forward. An unknown prime counts as 0 — check [known]. */
    fun track(t: MortgageTrackEntity, on: LocalDate, prime: Double?, cpi: Double?): Finance.Track {
        val rate = if (t.kind == "PRIME") (prime ?: 0.0) + t.rate else t.rate
        val bal = if (t.kind.endsWith("_CPI")) Finance.cpiAdjusted(t.balance, t.cpiBase, cpi ?: t.cpiBase) else t.balance
        val base = Finance.Track(t.name, bal, rate, t.monthsLeft, t.method == "EQUAL_PRINCIPAL")
        val from = runCatching { LocalDate.parse(t.balanceDate) }.getOrNull() ?: return base
        return Finance.rollForward(base, Finance.paymentsMade(from, t.payDay, on))
    }

    fun payDate(tracks: List<MortgageTrackEntity>, ym: YearMonth): LocalDate = ym.atDay((tracks.minOfOrNull { it.payDay } ?: 1).coerceIn(1, ym.lengthOfMonth()))

    /** What all tracks take in [ym] (0 = finished); null while a prime track has no prime rate. */
    fun paymentIn(tracks: List<MortgageTrackEntity>, ym: YearMonth, prime: Double?, cpi: Double?): Double? {
        if (tracks.any { !known(it, prime) }) return null
        val sum = tracks.sumOf { Finance.payment(track(it, ym.atDay(it.payDay.coerceIn(1, ym.lengthOfMonth())).minusDays(1), prime, cpi)) }
        return Math.round(sum * 100) / 100.0
    }

    fun isBill(b: RecurringPaymentEntity, title: String) = b.category == CAT || b.title.trim() == title

    private fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    /** Is this month's mortgage already among the expenses? */
    fun inBudget(entries: List<BudgetEntryEntity>, ym: YearMonth, title: String) = entries.any { e ->
        e.deletedAt == null && e.kind == "EXPENSE" && (e.category == CAT || e.note.contains(title, true)) &&
            YearMonth.from(day(e.date)).let { it == ym || (e.monthly && !it.isAfter(ym) && (e.untilMonth.isBlank() || ym.toString() <= e.untilMonth)) }
    }

    /**
     * Writes this month's payment when its day has come, and keeps the "mortgage" bill (when there is one) at the right amount
     * and date. [update] = the tracks or the prime were just changed by hand, so an entry written by the app is corrected too.
     */
    suspend fun record(c: Context, update: Boolean = false, today: LocalDate = LocalDate.now(zone)) = lock.withLock {
        val k = (c.applicationContext as SmartFamilyApp).container
        val s = k.settings.current()
        // a phone that has not received the family's data yet does not write
        if (s.userId.isBlank() || (s.supabaseConfigured && k.api.isSignedIn && s.lastSyncAt == 0L)) return@withLock
        val auto = c.getSharedPreferences("sf_finance", Context.MODE_PRIVATE)
        val title = c.getString(R.string.mg_bill_title)
        val ym = YearMonth.from(today)
        var changed = false
        val fams = k.db.members().all().filter { it.userId == s.userId && it.deletedAt == null && it.status == "ACTIVE" && Role.parse(it.role).let { r -> r != Role.CHILD && r != Role.GUEST } }.map { it.familyId }.distinct()
        for (fam in fams) {
            val tracks = k.db.mortgageTracks().observeForFamily(fam).first()
            if (tracks.isEmpty()) continue
            val prime = Rates.prime(c); val cpi = Rates.cpi(c)
            val now = System.currentTimeMillis()
            val pay = paymentIn(tracks, ym, prime, cpi) ?: continue
            val date = payDate(tracks, ym)
            val id = entryId(fam, ym)
            val old = k.db.budgetEntrys().get(id)
            if (!today.isBefore(date)) {
                if (old == null && pay > 0 && !inBudget(k.db.budgetEntrys().allForFamily(fam), ym, title)) {
                    k.db.budgetEntrys().upsert(BudgetEntryEntity(id = id, familyId = fam, kind = "EXPENSE", amount = pay, category = CAT, note = title,
                        date = date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), payer = s.userId, createdBy = s.userId, dirty = true))
                    auto.edit().putString("auto_$id", pay.toString()).apply(); changed = true
                } else if (update && old != null && old.deletedAt == null && abs(old.amount - pay) >= 0.01 && auto.getString("auto_$id", null).let { it == null || it.toDoubleOrNull() == old.amount }) {
                    k.db.budgetEntrys().upsert(old.copy(amount = pay, updatedAt = now, dirty = true))
                    auto.edit().putString("auto_$id", pay.toString()).apply(); changed = true
                }
            }
            k.db.recurringPayments().observeForFamily(fam).first().firstOrNull { isBill(it, title) && it.period == "MONTH" }?.let { b ->
                val due = if (today.isBefore(date)) ym else ym.plusMonths(1)
                val next = payDate(tracks, due)
                val amount = paymentIn(tracks, due, prime, cpi) ?: b.amount
                val upd = b.copy(amount = Math.round(amount).toDouble(), nextDate = next.toString(), dayOfMonth = next.dayOfMonth, active = b.active && amount > 0)
                if (upd != b) { k.db.recurringPayments().upsert(upd.copy(updatedAt = now, dirty = true)); changed = true }
            }
        }
        if (changed) SyncScheduler.requestSoon(c)
    }
}

/** 2.9: what is still going to leave the account this month — so the budget shows the whole month, not only what was paid. */
object ToCome {
    /** [amount] null = not known (a prime track without the prime rate). */
    data class Item(val title: String, val date: LocalDate?, val amount: Double?, val kind: String)   // kind: MORTGAGE, BILL, PLANNED

    fun of(entries: List<BudgetEntryEntity>, bills: List<RecurringPaymentEntity>, tracks: List<MortgageTrackEntity>, planned: List<PlannedExpenseEntity>,
           today: LocalDate, prime: Double?, cpi: Double?, mortgageTitle: String): List<Item> {
        val ym = YearMonth.from(today)
        val end = ym.atEndOfMonth()
        val out = mutableListOf<Item>()
        val live = tracks.filter { it.deletedAt == null }
        if (live.isNotEmpty() && !Mortgage.inBudget(entries, ym, mortgageTitle)) {
            val date = Mortgage.payDate(live, ym)
            val pay = Mortgage.paymentIn(live, ym, prime, cpi)
            // after the pay day it is written by itself; if it is missing then, the user deleted it — unless the prime is not known
            if (pay == null || (pay > 0 && !today.isAfter(date))) out += Item(mortgageTitle, date, pay, "MORTGAGE")
        }
        bills.filter { it.deletedAt == null && it.active && it.amount > 0 && (live.isEmpty() || !Mortgage.isBill(it, mortgageTitle)) }.forEach { b ->
            val d = runCatching { LocalDate.parse(b.nextDate) }.getOrNull() ?: return@forEach
            if (d.isAfter(end) || entries.any { Bills.looksPaid(it, b, b.amount, d.minusDays(7), today) }) return@forEach
            out += Item(b.title, d, b.amount, "BILL")
        }
        planned.filter { it.deletedAt == null && it.status == "PLANNED" && it.targetMonth == ym.toString() && it.parentId.isBlank() && !Finance.isIncomeCat(it.category) }
            .forEach { out += Item(it.title, null, it.estimate, "PLANNED") }
        return out.sortedBy { it.date ?: end }
    }
    fun sum(l: List<Item>) = l.sumOf { it.amount ?: 0.0 }

    /** 3.0: what leaves the account in the coming week — also when the week crosses into the next month. */
    fun week(entries: List<BudgetEntryEntity>, bills: List<RecurringPaymentEntity>, tracks: List<MortgageTrackEntity>, today: LocalDate, prime: Double?, cpi: Double?, mortgageTitle: String): List<Item> {
        val until = today.plusDays(7)
        val now = of(entries, bills, tracks, emptyList(), today, prime, cpi, mortgageTitle).filter { it.date == null || !it.date.isAfter(until) }
        if (YearMonth.from(until) == YearMonth.from(today)) return now
        val next = YearMonth.from(until)
        val live = tracks.filter { it.deletedAt == null }
        val out = now.toMutableList()
        if (live.isNotEmpty()) {
            val date = Mortgage.payDate(live, next); val pay = Mortgage.paymentIn(live, next, prime, cpi)
            if (!date.isAfter(until) && (pay == null || pay > 0)) out += Item(mortgageTitle, date, pay, "MORTGAGE")
        }
        bills.filter { it.deletedAt == null && it.active && it.amount > 0 && (live.isEmpty() || !Mortgage.isBill(it, mortgageTitle)) }.forEach { b ->
            val d = runCatching { LocalDate.parse(b.nextDate) }.getOrNull() ?: return@forEach
            if (YearMonth.from(d) == next && !d.isAfter(until) && entries.none { Bills.looksPaid(it, b, b.amount, d.minusDays(7), today) }) out += Item(b.title, d, b.amount, "BILL")
        }
        return out.sortedBy { it.date }
    }
}
