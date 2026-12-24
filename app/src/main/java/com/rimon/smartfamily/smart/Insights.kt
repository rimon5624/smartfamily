package com.rimon.smartfamily.smart

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** 3.1: the past week (Sunday to Saturday) against the four weeks before it. Mortgage, bills and other once-a-month payments are kept apart. */
object WeekSummary {
    data class Result(val from: LocalDate, val to: LocalDate, val spent: Double, val average: Double, val fixed: Double,
                      val top: List<Pair<String, Double>>, /** a category that jumped: name, this week, its usual week */ val unusual: Triple<String, Double, Double>?)

    /** [saturday] = the last day of the week. null = nothing was spent. */
    fun of(entries: List<Finance.Entry>, saturday: LocalDate): Result? {
        val from = saturday.minusDays(6)
        val all = entries.filter { !it.income && !it.monthly }
        val (fixed, daily) = all.partition { Finance.onceAMonth(it.category) }
        fun week(l: List<Finance.Entry>, back: Long) = l.filter { !it.date.isBefore(from.minusWeeks(back)) && !it.date.isAfter(saturday.minusWeeks(back)) }
        val now = week(daily, 0); val paid = week(fixed, 0).sumOf { it.amount }
        if (now.isEmpty() && paid == 0.0) return null
        // only weeks in which something was recorded count in the average
        val before = (1L..4L).map { week(daily, it) }.filter { it.isNotEmpty() }
        val cats = now.groupBy { Finance.mainCat(it.category) }.mapValues { e -> e.value.sumOf { it.amount } }
        val usual = { k: String -> if (before.isEmpty()) 0.0 else before.sumOf { w -> w.filter { Finance.mainCat(it.category) == k }.sumOf { it.amount } } / before.size }
        val jump = if (before.size < 2) null else cats.map { Triple(it.key, it.value, usual(it.key)) }.filter { (_, v, u) -> v - u >= 100 && v >= u * 1.5 }.maxByOrNull { it.second - it.third }
        return Result(from, saturday, now.sumOf { it.amount }, if (before.isEmpty()) 0.0 else before.sumOf { w -> w.sumOf { it.amount } } / before.size, paid,
            cats.entries.sortedByDescending { it.value }.filter { it.value > 0 }.take(3).map { it.key to it.value }, jump)
    }
}

/** 3.1: a subscription that went up, the same charge twice on one day, a bill much higher than usual. */
object Anomalies {
    enum class Kind { PRICE_UP, DOUBLE, HIGH }
    data class Item(val kind: Kind, val title: String, val amount: Double, val before: Double, val date: LocalDate) {
        val key get() = "${kind.name}|${title.lowercase()}|$date|${"%.2f".format(java.util.Locale.US, amount)}"
    }

    fun find(entries: List<Finance.Entry>, today: LocalDate, days: Long = 14): List<Item> {
        val out = mutableListOf<Item>()
        val since = today.minusDays(days)
        fun name(e: Finance.Entry) = e.note.substringBefore(" · ").trim()
        val groups = entries.filter { !it.income && !it.monthly && it.amount > 0 && name(it).length >= 2 && !it.date.isAfter(today) }.groupBy { name(it).lowercase() }
        for ((_, list) in groups) {
            val l = list.sortedBy { it.date }
            // the same amount at the same place on the same day (an installment has its number in the note, so it differs)
            l.filter { !it.date.isBefore(since) && it.amount >= 20 }.groupBy { Triple(it.date, it.amount, it.note) }.filter { it.value.size > 1 }
                .forEach { (k, _) -> out += Item(Kind.DOUBLE, name(l.last()), k.second, 0.0, k.first) }
            // once a month: one payment in each of the last months
            val months = l.groupBy { YearMonth.from(it.date) }
            if (months.size < 3 || months.values.any { it.size > 1 }) continue
            val last = l.last(); val prev = l.dropLast(1).takeLast(3)
            if (last.date.isBefore(since) || ChronoUnit.DAYS.between(prev.last().date, last.date) > 75) continue
            val p = prev.takeLast(2).map { it.amount }
            if (abs(p[0] - p[1]) <= p[1] * 0.01) { if (last.amount > p[1] * 1.03 && last.amount - p[1] >= 1) out += Item(Kind.PRICE_UP, name(last), last.amount, p[1], last.date) }
            else { val avg = prev.map { it.amount }.average(); if (last.amount >= avg * 1.4 && last.amount - avg >= 50) out += Item(Kind.HIGH, name(last), last.amount, avg, last.date) }
        }
        return out.sortedByDescending { it.date }
    }
}
