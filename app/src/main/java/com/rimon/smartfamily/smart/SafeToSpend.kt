package com.rimon.smartfamily.smart

import com.rimon.smartfamily.data.db.IncomeSourceEntity
import java.time.LocalDate
import java.time.YearMonth

/**
 * 3.0 "How much can we spend today": what is left this month after everything that is still going to leave the account
 * (mortgage, bills, planned expenses), divided by the days that are left.
 * The money for the month = what came in + regular incomes that have not arrived yet; with an overall cap, the lower of the two.
 */
object SafeToSpend {
    /**
     * [today] = what may still be spent today (never below 0); [left] = for the rest of the month (below 0 = over);
     * [byCap] = the overall cap decided, not the income.
     */
    data class Result(val today: Double, val left: Double, val spentToday: Double, val days: Int, val byCap: Boolean, val expectedIncome: Double, val toCome: Double)

    /** Regular incomes of this month that have not arrived yet; one that is more than 10 days late is not counted on. */
    fun expectedIncome(entries: List<Finance.Entry>, sources: List<IncomeSourceEntity>, today: LocalDate): Double =
        sources.filter { it.active && it.deletedAt == null }.sumOf { s ->
            val due = Finance.expectedSalaryMonth(today, s.payDay)
            val got = entries.any { Finance.matchesSource(it, s.title, s.earner) && (Finance.salaryMonth(it) == due || Finance.inMonth(it, YearMonth.from(today))) }
            val payDate = today.withDayOfMonth(s.payDay.coerceIn(1, today.lengthOfMonth()))
            if (got || today.isAfter(payDate.plusDays(10))) 0.0 else Finance.sourceAverage(entries, s.title, s.earner, due) ?: s.expectedNet
        }

    /** null = there is neither an income nor a cap, so there is nothing to work it out from. */
    fun of(entries: List<Finance.Entry>, sources: List<IncomeSourceEntity>, cap: Double, toCome: Double, today: LocalDate): Result? {
        val ym = YearMonth.from(today)
        val expected = expectedIncome(entries, sources, today)
        val income = Finance.total(entries, ym, true) + expected
        val spent = Finance.total(entries, ym, false)
        val byIncome = if (income > 0) income - spent - toCome else null
        val byCap = if (cap > 0) cap - spent - toCome else null
        val left = listOfNotNull(byIncome, byCap).minOrNull() ?: return null
        val days = ym.lengthOfMonth() - today.dayOfMonth + 1
        // what was already spent today comes out of today's share (a mortgage or a bill does not: it was set aside)
        val spentToday = entries.filter { !it.income && !it.monthly && it.date == today && !Finance.onceAMonth(it.category) }.sumOf { it.amount }
        return Result(((left + spentToday) / days - spentToday).coerceAtLeast(0.0), left, spentToday, days, byCap != null && left == byCap, expected, toCome)
    }
}
