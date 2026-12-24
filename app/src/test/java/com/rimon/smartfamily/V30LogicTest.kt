package com.rimon.smartfamily

import com.rimon.smartfamily.data.db.IncomeSourceEntity
import com.rimon.smartfamily.data.db.MortgageTrackEntity
import com.rimon.smartfamily.data.db.RecurringPaymentEntity
import com.rimon.smartfamily.smart.Finance
import com.rimon.smartfamily.smart.SafeToSpend
import com.rimon.smartfamily.smart.ToCome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class V30LogicTest {
    private fun d(s: String) = LocalDate.parse(s)
    private fun out(a: Double, day: String, cat: String = "food") = Finance.Entry(a, cat, "", d(day), false)
    private fun inc(a: Double, day: String, note: String = "") = Finance.Entry(a, "salary", note, d(day), true)
    private val job = IncomeSourceEntity(id = "s", familyId = "f", title = "עבודה", expectedNet = 9000.0, payDay = 10, createdBy = "u")

    @Test fun whatIsLeftIsDividedByTheDaysLeft() {
        // 10,000 in, 4,000 out, 1,000 still to come; 22 December = 10 days left with today
        val e = listOf(inc(10_000.0, "2026-12-10"), out(4000.0, "2026-12-15"))
        val r = SafeToSpend.of(e, emptyList(), 0.0, 1000.0, d("2026-12-22"))!!
        assertEquals(5000.0, r.left, 0.01); assertEquals(10, r.days); assertEquals(500.0, r.today, 0.01); assertFalse(r.byCap)
        // 200 spent today leaves 300 for today, not a new average
        assertEquals(300.0, SafeToSpend.of(e + out(200.0, "2026-12-22"), emptyList(), 0.0, 1000.0, d("2026-12-22"))!!.today, 0.01)
        // the mortgage of today was set aside: it does not eat today's share
        assertEquals(500.0, SafeToSpend.of(e + out(1000.0, "2026-12-22", "housing.mortgage"), emptyList(), 0.0, 0.0, d("2026-12-22"))!!.today, 0.01)
    }

    @Test fun capIncomeAndNothing() {
        val e = listOf(inc(10_000.0, "2026-12-10"), out(4000.0, "2026-12-15"))
        val r = SafeToSpend.of(e, emptyList(), 4500.0, 0.0, d("2026-12-22"))!!
        assertTrue(r.byCap); assertEquals(50.0, r.today, 0.01)
        assertEquals("over: nothing more today", 0.0, SafeToSpend.of(e, emptyList(), 3000.0, 0.0, d("2026-12-22"))!!.today, 0.01)
        assertNull(SafeToSpend.of(listOf(out(50.0, "2026-12-01")), emptyList(), 0.0, 0.0, d("2026-12-22")))
    }

    @Test fun salaryNotInYet() {
        assertEquals(9000.0, SafeToSpend.expectedIncome(emptyList(), listOf(job), d("2026-12-05")), 0.01)
        assertEquals("came in", 0.0, SafeToSpend.expectedIncome(listOf(inc(9100.0, "2026-12-09", "עבודה")), listOf(job), d("2026-12-12")), 0.01)
        assertEquals("very late: not counted on", 0.0, SafeToSpend.expectedIncome(emptyList(), listOf(job), d("2026-12-25")), 0.01)
        assertEquals(0.0, SafeToSpend.expectedIncome(emptyList(), listOf(job.copy(active = false)), d("2026-12-05")), 0.01)
    }

    @Test fun theWeekCrossesIntoTheNextMonth() {
        val bills = listOf(RecurringPaymentEntity(id = "1", familyId = "f", title = "גז", amount = 90.0, nextDate = "2027-01-02", createdBy = "u"),
            RecurringPaymentEntity(id = "2", familyId = "f", title = "מים", amount = 70.0, nextDate = "2027-01-20", createdBy = "u"))
        val t = MortgageTrackEntity(id = "t", familyId = "f", name = "", kind = "FIXED", balance = 240_000.0, balanceDate = "2026-11-20", rate = 0.0, monthsLeft = 240, payDay = 1, createdBy = "u")
        val l = ToCome.week(emptyList(), bills, listOf(t), d("2026-12-28"), null, null, "משכנתא")
        assertEquals(listOf("משכנתא", "גז"), l.map { it.title })
        assertEquals(1000.0, l[0].amount!!, 0.01)
    }
}
