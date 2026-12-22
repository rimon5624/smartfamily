package com.rimon.smartfamily

import com.rimon.smartfamily.smart.Finance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class FinanceTest {
    @Test fun spitzerPayment() {
        // 1,000,000 over 360 months at 5% → about 5,368.22
        assertEquals(5368.22, Finance.payment(Finance.Track("a", 1_000_000.0, 5.0, 360)), 0.5)
        assertEquals(1000.0, Finance.payment(Finance.Track("z", 12_000.0, 0.0, 12)), 0.01)
    }

    @Test fun scheduleEndsAtZero() {
        val rows = Finance.schedule(Finance.Track("a", 100_000.0, 4.0, 120))
        assertEquals(120, rows.size); assertEquals(0.0, rows.last().balanceAfter, 1.0)
        val eq = Finance.schedule(Finance.Track("b", 120_000.0, 4.0, 120, equalPrincipal = true))
        assertEquals(1000.0, eq.first().principal, 0.01)
    }

    @Test fun prepaySavesInterest() {
        val t = Finance.Track("a", 500_000.0, 5.0, 240)
        val short = Finance.prepay(t, 100_000.0, shortenTerm = true)
        val lower = Finance.prepay(t, 100_000.0, shortenTerm = false)
        assertTrue(short.newMonths < 240); assertTrue(lower.newPayment < Finance.payment(t))
        assertTrue(short.interestSaved > lower.interestSaved); assertTrue(lower.interestSaved > 0)
    }

    private fun e(a: Double, c: String, n: String, d: String, inc: Boolean = false) = Finance.Entry(a, c, n, LocalDate.parse(d), inc)

    @Test fun subscriptionsFound() {
        val list = (8..11).map { e(54.90, "other", "Netflix", "2026-%02d-05".format(it)) } + e(300.0, "food.super", "רמי לוי", "2026-11-03")
        val subs = Finance.subscriptions(list, LocalDate.parse("2026-12-11"), emptyList())
        assertEquals(listOf("Netflix"), subs.map { it.merchant })
        assertTrue(Finance.subscriptions(list, LocalDate.parse("2026-12-11"), listOf("netflix")).isEmpty())
    }

    @Test fun anomaliesAndAverage() {
        val list = (9..11).map { e(1000.0, "food.super", "s", "2026-%02d-10".format(it)) } + e(2000.0, "food.super", "s", "2026-12-05")
        assertEquals(1000.0, Finance.average(list, YearMonth.of(2026, 12))["food"]!!, 0.01)
        val a = Finance.anomalies(list, LocalDate.parse("2026-12-20"))
        assertEquals("food", a.single().category)
    }

    @Test fun billingCycle() {
        val (from, bill) = Finance.cycle(LocalDate.parse("2026-12-11"), 10)
        assertEquals(LocalDate.parse("2027-01-10"), bill); assertTrue(!from.isAfter(LocalDate.parse("2026-12-11")))
    }

    @Test fun savingAndMaaser() {
        assertEquals(1000.0, Finance.monthlySaving(12_000.0, 0.0, YearMonth.of(2027, 11), LocalDate.parse("2026-12-11"))!!, 100.0)
        assertEquals(500.0, Finance.maaserOpen(10_000.0, 500.0, 10.0), 0.001)
        assertEquals(25, Finance.savingsRate(20_000.0, 15_000.0))
    }

    @Test fun endMonthAndPayments() {
        val bd = LocalDate.parse("2026-12-11")
        // pay day still ahead this month → December counts
        assertEquals(1, Finance.paymentsUntil(bd, 15, YearMonth.of(2026, 12)))
        assertEquals(181, Finance.paymentsUntil(bd, 15, YearMonth.of(2041, 12)))
        // pay day already passed → first payment in January
        assertEquals(180, Finance.paymentsUntil(bd, 1, YearMonth.of(2041, 12)))
        assertEquals(YearMonth.of(2041, 12), Finance.lastPayment(bd, 1, 180))
        assertEquals(YearMonth.of(2041, 12), Finance.lastPayment(bd, 15, 181))
    }

    @Test fun salaryMonths() {
        assertEquals(YearMonth.of(2026, 11), Finance.salaryMonthOf(LocalDate.parse("2026-12-10")))
        assertEquals(YearMonth.of(2026, 12), Finance.salaryMonthOf(LocalDate.parse("2026-12-28")))
        assertEquals(YearMonth.of(2026, 11), Finance.expectedSalaryMonth(LocalDate.parse("2026-12-03"), 10))
        val e = Finance.Entry(9000.0, "salary", "x", LocalDate.parse("2026-12-10"), true, forMonth = "2026-10")
        assertEquals(YearMonth.of(2026, 10), Finance.salaryMonth(e))
    }

    @Test fun learnedSalaryAverage() {
        val list = listOf(
            Finance.Entry(12000.0, "salary", "משכורת – בתיה", LocalDate.parse("2026-10-10"), true),
            Finance.Entry(14000.0, "salary", "משכורת – בתיה", LocalDate.parse("2026-11-10"), true),
            Finance.Entry(500.0, "gift_in", "מתנה", LocalDate.parse("2026-11-12"), true),
        )
        // salary for December's pay (Nov) → average of Sep (none), Oct... months before Nov: Oct (paid Nov 10) and Sep (paid Oct 10)
        assertEquals(13000.0, Finance.sourceAverage(list, "משכורת – בתיה", "", YearMonth.of(2026, 11))!!, 0.01)
        assertTrue(Finance.isIncomeCat("refund")); assertTrue(!Finance.isIncomeCat("food.super"))
    }

    @Test fun fixedEntriesStartAndEnd() {
        val rent = Finance.Entry(100.0, "housing", "r", LocalDate.parse("2026-03-10"), false, monthly = true, until = "2026-05")
        fun t(m: Int) = Finance.total(listOf(rent), YearMonth.of(2026, m), false)
        assertEquals(0.0, t(2), 0.0); assertEquals(100.0, t(3), 0.0); assertEquals(100.0, t(5), 0.0); assertEquals(0.0, t(6), 0.0)
        val open = rent.copy(until = "", income = true)
        assertEquals(200.0, Finance.yearTotal(listOf(open), 2026, LocalDate.parse("2026-04-15"), true), 0.0)
    }

    @Test fun billDates() {
        val n = LocalDate.parse("2027-01-31")
        assertEquals(LocalDate.parse("2026-12-31"), Finance.billDateIn(n, 1, YearMonth.of(2026, 12)))
        assertEquals(LocalDate.parse("2027-02-28"), Finance.billDateIn(n, 1, YearMonth.of(2027, 2)))
        assertEquals(null, Finance.billDateIn(n, 2, YearMonth.of(2027, 2))); assertEquals(null, Finance.billDateIn(n, 12, YearMonth.of(2026, 12)))
        assertEquals(LocalDate.parse("2026-01-31"), Finance.billDateIn(n, 12, YearMonth.of(2026, 1)))
    }
}
