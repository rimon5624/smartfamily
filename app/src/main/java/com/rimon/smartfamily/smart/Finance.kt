package com.rimon.smartfamily.smart

import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.pow

/**
 * 2.6 money math — pure Kotlin (no Android), unit-tested:
 * mortgage payments and schedules, prepayment, month totals, averages, anomalies, forecast, subscription detection,
 * planned-expense savings, maaser.
 */
object Finance {

    // ------------------------------------------------------------------ mortgage
    data class Track(val name: String, val balance: Double, val yearlyRate: Double, val months: Int, val equalPrincipal: Boolean = false)
    data class Row(val month: Int, val payment: Double, val interest: Double, val principal: Double, val balanceAfter: Double)

    /** Monthly payment now (Spitzer = equal payments; equal principal = first payment). */
    fun payment(t: Track): Double {
        if (t.months <= 0 || t.balance <= 0) return 0.0
        val r = t.yearlyRate / 100.0 / 12.0
        return if (t.equalPrincipal) t.balance / t.months + t.balance * r
        else if (abs(r) < 1e-12) t.balance / t.months
        else t.balance * r / (1 - (1 + r).pow(-t.months))
    }

    fun schedule(t: Track): List<Row> {
        val out = ArrayList<Row>(t.months.coerceAtLeast(0))
        var bal = t.balance
        val r = t.yearlyRate / 100.0 / 12.0
        val fixed = payment(t)
        val principalEach = if (t.months > 0) t.balance / t.months else 0.0
        for (m in 1..t.months) {
            if (bal <= 0.005) break
            val interest = bal * r
            val principal = (if (t.equalPrincipal) principalEach else fixed - interest).coerceAtMost(bal)
            bal -= principal
            out += Row(m, principal + interest, interest, principal, bal.coerceAtLeast(0.0))
        }
        return out
    }

    fun interestLeft(t: Track): Double = schedule(t).sumOf { it.interest }

    data class Prepay(val newPayment: Double, val newMonths: Int, val interestSaved: Double)

    /** Prepaying [amount] now: either keep the term and lower the payment, or keep the payment and shorten the term. */
    fun prepay(t: Track, amount: Double, shortenTerm: Boolean): Prepay {
        val before = interestLeft(t)
        val left = (t.balance - amount).coerceAtLeast(0.0)
        if (left <= 0) return Prepay(0.0, 0, before)
        if (!shortenTerm) {
            val nt = t.copy(balance = left)
            return Prepay(payment(nt), t.months, before - interestLeft(nt))
        }
        val pay = payment(t)
        var n = 1
        while (n < t.months && payment(t.copy(balance = left, months = n)) > pay) n++
        val nt = t.copy(balance = left, months = n)
        return Prepay(payment(nt), n, before - interestLeft(nt))
    }

    /** A CPI-linked balance moves with the index: balance × (cpi now / cpi when the balance was written). */
    fun cpiAdjusted(balance: Double, cpiBase: Double, cpiNow: Double): Double =
        if (cpiBase > 0 && cpiNow > 0) balance * cpiNow / cpiBase else balance

    /** Months between the balance date and today (payments already made since then). */
    fun monthsSince(from: LocalDate, today: LocalDate): Int =
        ((today.year - from.year) * 12 + (today.monthValue - from.monthValue)).coerceAtLeast(0)

    /**
     * 2.9: payments made from the balance date up to and including [on], by the pay day — the same count [firstPayment] and
     * [lastPayment] use (counting calendar months alone was a payment ahead until the pay day came).
     */
    fun paymentsMade(balanceDate: LocalDate, payDay: Int, on: LocalDate): Int {
        val f = firstPayment(balanceDate, payDay)
        val paidThisMonth = on.dayOfMonth >= payDay.coerceIn(1, YearMonth.from(on).lengthOfMonth())
        return ((on.year - f.year) * 12 + (on.monthValue - f.monthValue) + if (paidThisMonth) 1 else 0).coerceAtLeast(0)
    }

    /** The month of the first payment after the balance date (this month if the pay day is still ahead). */
    private fun firstPayment(balanceDate: LocalDate, payDay: Int): YearMonth =
        YearMonth.from(balanceDate).let { if (payDay > balanceDate.dayOfMonth) it else it.plusMonths(1) }

    /** 2.6.1: payments left from the balance date up to and including the last payment month. */
    fun paymentsUntil(balanceDate: LocalDate, payDay: Int, last: YearMonth): Int {
        val f = firstPayment(balanceDate, payDay)
        return ((last.year - f.year) * 12 + (last.monthValue - f.monthValue) + 1).coerceAtLeast(0)
    }

    /** 2.6.1: the month of the last payment, from the number of payments left at the balance date. */
    fun lastPayment(balanceDate: LocalDate, payDay: Int, months: Int): YearMonth = firstPayment(balanceDate, payDay).plusMonths((months - 1).toLong().coerceAtLeast(0))

    /** Rolls a track forward from its balance date to today (payments made in between). */
    fun rollForward(t: Track, paymentsMade: Int): Track {
        if (paymentsMade <= 0) return t
        val rows = schedule(t)
        val last = rows.getOrNull(paymentsMade - 1) ?: return t.copy(balance = 0.0, months = 0)
        return t.copy(balance = last.balanceAfter, months = (t.months - paymentsMade).coerceAtLeast(0))
    }

    // ------------------------------------------------------------------ budget analysis
    data class Entry(val amount: Double, val category: String, val note: String, val date: LocalDate, val income: Boolean, val monthly: Boolean = false,
                     val forMonth: String = "", val payer: String = "", val until: String = "")

    /** Whether an entry counts in [ym]: its own month, or — for a fixed one — every month from its first to its last (2.8, "until"). */
    fun inMonth(e: Entry, ym: YearMonth): Boolean {
        val first = YearMonth.from(e.date)
        if (!e.monthly) return first == ym
        return !first.isAfter(ym) && (e.until.isBlank() || ym.toString() <= e.until)
    }

    /** 2.8: a year's total up to this month — a fixed entry must not count in months that have not come yet. */
    fun yearTotal(entries: List<Entry>, year: Int, today: LocalDate, income: Boolean): Double =
        monthsSoFar(year, today).sumOf { total(entries, it, income) }
    fun yearOf(entries: List<Entry>, year: Int, today: LocalDate, category: String): Double =
        monthsSoFar(year, today).sumOf { byCategory(entries, it)[category] ?: 0.0 }
    fun monthsSoFar(year: Int, today: LocalDate): List<YearMonth> = (1..12).map { YearMonth.of(year, it) }.filter { !it.isAfter(YearMonth.from(today)) }

    /** 2.8: the date of a bill inside [ym] (null = not in this month), from its next date and its period in months. */
    fun billDateIn(next: LocalDate, periodMonths: Int, ym: YearMonth): LocalDate? {
        val diff = (ym.year - next.year) * 12 + (ym.monthValue - next.monthValue)
        return if (diff % periodMonths == 0) ym.atDay(next.dayOfMonth.coerceAtMost(ym.lengthOfMonth())) else null
    }

    fun mainCat(k: String) = k.substringBefore('.')

    /** 2.7 income categories (an income entry, or a planned one-off income, uses one of these). */
    val INCOME_KEYS = listOf("salary", "bonus", "refund", "gift_in", "sale", "allowance", "rent_in", "income_other")
    fun isIncomeCat(k: String) = mainCat(k) in INCOME_KEYS
    /** Regular incomes; the rest are one-offs. */
    val REGULAR_INCOME = setOf("salary", "allowance", "rent_in")

    /** 2.7: the month a salary paid on [paid] is for: paid by the 15th → the month before. */
    fun salaryMonthOf(paid: LocalDate): YearMonth = if (paid.dayOfMonth <= 15) YearMonth.from(paid).minusMonths(1) else YearMonth.from(paid)
    /** The salary month of an entry: its own "for month" when set, otherwise worked out from the day it came in. */
    fun salaryMonth(e: Entry): YearMonth = runCatching { YearMonth.parse(e.forMonth) }.getOrNull() ?: salaryMonthOf(e.date)
    /** The salary month due around this month's pay day. */
    fun expectedSalaryMonth(today: LocalDate, payDay: Int): YearMonth =
        salaryMonthOf(today.withDayOfMonth(payDay.coerceIn(1, YearMonth.from(today).lengthOfMonth())))
    /** Whether an income entry belongs to a regular income source (its name in the note, or the earner's salary). */
    fun matchesSource(e: Entry, title: String, earner: String) =
        e.income && ((title.isNotBlank() && e.note.contains(title, ignoreCase = true)) || (earner.isNotBlank() && e.payer == earner && mainCat(e.category) == "salary"))
    /** Average of what a source really brought over the [n] salary months before [month] (months with nothing are skipped); null if none. */
    fun sourceAverage(entries: List<Entry>, title: String, earner: String, month: YearMonth, n: Int = 3): Double? {
        val sums = (1..n).map { k -> val m = month.minusMonths(k.toLong()); entries.filter { matchesSource(it, title, earner) && salaryMonth(it) == m }.sumOf { it.amount } }.filter { it > 0 }
        return if (sums.isEmpty()) null else sums.average()
    }

    /** Expenses of one month by main category; fixed monthly items count in every month. */
    fun byCategory(entries: List<Entry>, ym: YearMonth): Map<String, Double> =
        entries.filter { !it.income && inMonth(it, ym) }
            .groupBy { mainCat(it.category) }.mapValues { e -> e.value.sumOf { it.amount } }

    fun total(entries: List<Entry>, ym: YearMonth, income: Boolean): Double =
        entries.filter { it.income == income && inMonth(it, ym) }.sumOf { it.amount }

    /** Average by category over the [n] months before [ym]. */
    fun average(entries: List<Entry>, ym: YearMonth, n: Int = 3): Map<String, Double> {
        val sums = HashMap<String, Double>()
        for (i in 1..n) byCategory(entries, ym.minusMonths(i.toLong())).forEach { (k, v) -> sums[k] = (sums[k] ?: 0.0) + v }
        return sums.mapValues { it.value / n }
    }

    data class Anomaly(val category: String, val now: Double, val average: Double) { val pct get() = if (average > 0) ((now / average - 1) * 100).toInt() else 0 }

    /** Categories already at least 30% (and 200 ₪) above their 3-month average this month. */
    fun anomalies(entries: List<Entry>, today: LocalDate): List<Anomaly> {
        val ym = YearMonth.from(today)
        val avg = average(entries, ym)
        // Spending is lumpy (fuel, a big shop), so month-to-date is NOT scaled up: only what was really spent already counts.
        return byCategory(entries, ym).mapNotNull { (k, v) ->
            val a = avg[k] ?: return@mapNotNull null
            if (a >= 100 && v > a * 1.3 && v - a >= 200) Anomaly(k, v, a) else null
        }.sortedByDescending { it.pct }
    }

    /** End-of-month expense forecast: variable spending at today's pace + fixed items still to come + planned one-offs. */
    fun forecast(entries: List<Entry>, today: LocalDate, fixedStillToCome: Double, plannedThisMonth: Double): Double {
        val ym = YearMonth.from(today)
        val once = entries.filter { !it.income && !it.monthly }
        // 2.9: a mortgage or an electricity bill comes once a month — it must not be multiplied by the days that are left
        val (lump, daily) = once.partition { mainCat(it.category) in ONCE_A_MONTH }
        val sofar = daily.filter { YearMonth.from(it.date) == ym }.sumOf { it.amount }
        val fixed = entries.filter { !it.income && it.monthly && inMonth(it, ym) }.sumOf { it.amount }
        val pace = sofar / today.dayOfMonth.coerceAtLeast(1) * ym.lengthOfMonth()
        // blend today's pace with the 3-month habit: early in the month the habit weighs more (lumpy spending)
        val before = (1..3).map { ym.minusMonths(it.toLong()) }
        val habit = daily.filter { YearMonth.from(it.date) in before }.sumOf { it.amount } / 3
        val lumpHabit = lump.filter { YearMonth.from(it.date) in before }.sumOf { it.amount } / 3
        val lumpNow = lump.filter { YearMonth.from(it.date) == ym }.sumOf { it.amount }
        val w = today.dayOfMonth.toDouble() / ym.lengthOfMonth()
        val variable = if (habit <= 0) pace else maxOf(sofar, w * pace + (1 - w) * habit)
        return variable + fixed + maxOf(lumpNow + fixedStillToCome, lumpHabit) + plannedThisMonth
    }
    fun onceAMonth(category: String) = mainCat(category) in ONCE_A_MONTH
    /** Expenses that come in one or two payments a month, not day by day. */
    private val ONCE_A_MONTH = setOf("housing", "bills", "insurance", "phone", "subscriptions")

    data class TopMerchant(val name: String, val total: Double, val count: Int)
    fun topMerchants(entries: List<Entry>, ym: YearMonth, n: Int = 5): List<TopMerchant> =
        entries.filter { !it.income && YearMonth.from(it.date) == ym && it.note.isNotBlank() }
            .groupBy { it.note.substringBefore(" · ").trim() }.map { (k, v) -> TopMerchant(k, v.sumOf { it.amount }, v.size) }
            .sortedByDescending { it.total }.take(n)

    data class Subscription(val merchant: String, val amount: Double, val months: Int)

    /** The same business charged in at least 3 of the last 4 months with a similar amount (±15%) → probably a subscription. */
    fun subscriptions(entries: List<Entry>, today: LocalDate, known: Collection<String>): List<Subscription> {
        val ym = YearMonth.from(today)
        val months = (0..3).map { ym.minusMonths(it.toLong()) }
        val knownLow = known.map { it.lowercase().trim() }
        return entries.filter { !it.income && !it.monthly && it.note.isNotBlank() && YearMonth.from(it.date) in months }
            .groupBy { it.note.substringBefore(" · ").trim().lowercase() }
            .mapNotNull { (k, v) ->
                if (knownLow.any { it.isNotBlank() && (k.contains(it) || it.contains(k)) }) return@mapNotNull null
                val perMonth = v.groupBy { YearMonth.from(it.date) }.mapValues { e -> e.value.sumOf { it.amount } }
                if (perMonth.size < 3) return@mapNotNull null
                val avg = perMonth.values.average()
                if (perMonth.values.all { abs(it - avg) <= avg * 0.15 }) Subscription(v.first().note.substringBefore(" · ").trim(), avg, perMonth.size) else null
            }.sortedByDescending { it.amount }
    }

    fun savingsRate(income: Double, expense: Double): Int = if (income > 0) (((income - expense) / income) * 100).toInt() else 0

    // ------------------------------------------------------------------ planned one-off expenses
    /** How much to put aside each month to reach [estimate] by [target] (null = no date). */
    fun monthlySaving(estimate: Double, saved: Double, target: YearMonth?, today: LocalDate): Double? {
        target ?: return null
        val left = (estimate - saved).coerceAtLeast(0.0)
        val months = ((target.year - today.year) * 12 + (target.monthValue - today.monthValue)).coerceAtLeast(0) + 1
        return left / months
    }

    // ------------------------------------------------------------------ maaser
    /** 10% of net income minus donations given = what is still open (negative = given ahead). */
    fun maaserOpen(income: Double, donations: Double, percent: Double = 10.0): Double = income * percent / 100.0 - donations

    // ------------------------------------------------------------------ card billing cycles
    /** The cycle that ends on the next billing day: (start inclusive, billing date). */
    fun cycle(today: LocalDate, billingDay: Int): Pair<LocalDate, LocalDate> {
        fun dayIn(ym: YearMonth) = ym.atDay(billingDay.coerceIn(1, ym.lengthOfMonth()))
        val thisMonth = dayIn(YearMonth.from(today))
        val next = if (today.isAfter(thisMonth)) dayIn(YearMonth.from(today).plusMonths(1)) else thisMonth
        val prev = dayIn(YearMonth.from(next).minusMonths(1))
        return prev.plusDays(1) to next
    }
}
