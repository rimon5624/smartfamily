package com.rimon.smartfamily

import com.rimon.smartfamily.data.db.BudgetEntryEntity
import com.rimon.smartfamily.data.db.MortgageTrackEntity
import com.rimon.smartfamily.data.db.RecurringPaymentEntity
import com.rimon.smartfamily.smart.Finance
import com.rimon.smartfamily.smart.Mortgage
import com.rimon.smartfamily.smart.RecipeText
import com.rimon.smartfamily.smart.ToCome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class V29LogicTest {
    private fun d(s: String) = LocalDate.parse(s)
    private fun ms(s: String) = d(s).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val fixed = MortgageTrackEntity(id = "t", familyId = "f", name = "", kind = "FIXED", balance = 240_000.0, balanceDate = "2026-11-20", rate = 0.0, monthsLeft = 240, payDay = 15, createdBy = "u")
    private val prime = fixed.copy(id = "p", kind = "PRIME", rate = -0.75)

    @Test fun paymentsAreCountedByThePayDay() {
        assertEquals(0, Finance.paymentsMade(d("2026-11-20"), 15, d("2026-12-14")))
        assertEquals(1, Finance.paymentsMade(d("2026-11-20"), 15, d("2026-12-15")))
        assertEquals(1, Finance.paymentsMade(d("2026-12-10"), 15, d("2026-12-23")))
        assertEquals(0, Finance.paymentsMade(d("2026-12-20"), 15, d("2026-12-23")))
        assertEquals(1, Finance.paymentsMade(d("2027-01-31"), 31, d("2027-02-28")))
    }

    @Test fun mortgagePaymentOfAMonth() {
        assertEquals(1000.0, Mortgage.paymentIn(listOf(fixed), YearMonth.of(2026, 12), null, null)!!, 0.001)
        assertNull(Mortgage.paymentIn(listOf(fixed, prime), YearMonth.of(2026, 12), null, null))
        assertTrue(Mortgage.paymentIn(listOf(fixed, prime), YearMonth.of(2026, 12), 4.75, null)!! > 2000)
        assertEquals("the last payment is still a payment", 1000.0, Mortgage.paymentIn(listOf(fixed.copy(monthsLeft = 1, balance = 1000.0)), YearMonth.of(2026, 12), null, null)!!, 0.001)
        assertEquals(0.0, Mortgage.paymentIn(listOf(fixed.copy(monthsLeft = 1, balance = 1000.0)), YearMonth.of(2027, 1), null, null)!!, 0.001)
    }

    @Test fun whatIsStillToCome() {
        val bills = listOf(
            RecurringPaymentEntity(id = "1", familyId = "f", title = "ועד בית", amount = 200.0, nextDate = "2026-12-10", createdBy = "u"),   // waits for "Paid"
            RecurringPaymentEntity(id = "2", familyId = "f", title = "חשמל", amount = 400.0, nextDate = "2026-12-12", createdBy = "u"),       // today
            RecurringPaymentEntity(id = "3", familyId = "f", title = "גז", amount = 90.0, nextDate = "2026-12-28", createdBy = "u"),          // paid by card already
            RecurringPaymentEntity(id = "4", familyId = "f", title = "מים", amount = 70.0, nextDate = "2027-01-02", createdBy = "u"),
            RecurringPaymentEntity(id = "5", familyId = "f", title = "משכנתא", amount = 1000.0, nextDate = "2026-12-15", category = Mortgage.CAT, createdBy = "u"))
        val gas = BudgetEntryEntity(id = "e", familyId = "f", amount = 92.0, note = "גז", date = ms("2026-12-26"), createdBy = "u")
        fun list(day: String, entries: List<BudgetEntryEntity>, tracks: List<MortgageTrackEntity> = listOf(fixed)) = ToCome.of(entries, bills, tracks, emptyList(), d(day), null, null, "משכנתא").map { it.title to it.amount }
        assertEquals(listOf("ועד בית" to 200.0, "חשמל" to 400.0, "משכנתא" to 1000.0), list("2026-12-12", listOf(gas)))
        assertEquals("a mortgage without tracks is an ordinary bill", 1, list("2026-12-12", listOf(gas), emptyList()).count { it.first == "משכנתא" })
        val paid = BudgetEntryEntity(id = "m", familyId = "f", amount = 1000.0, category = Mortgage.CAT, note = "משכנתא", date = ms("2026-12-15"), createdBy = "u")
        assertFalse(list("2026-12-15", listOf(gas, paid)).any { it.first == "משכנתא" })
        assertEquals("the prime is missing", listOf("משכנתא" to null), list("2026-12-23", listOf(gas), listOf(prime)).filter { it.first == "משכנתא" })
    }

    @Test fun theMortgageIsNotMultipliedInTheForecast() {
        val e = listOf(Finance.Entry(5000.0, "housing.mortgage", "משכנתא", d("2026-12-01"), false), Finance.Entry(1000.0, "food", "", d("2026-12-05"), false))
        assertEquals(5000 + 1000.0 / 10 * 31, Finance.forecast(e, d("2026-12-10"), 0.0, 0.0), 0.01)
        assertEquals(5000 + 300 + 1000.0 / 10 * 31, Finance.forecast(e, d("2026-12-10"), 300.0, 0.0), 0.01)
    }

    @Test fun ingredientsMatchByWholeWords() {
        assertTrue(RecipeText.sameFood("חלב 3%", "חלב")); assertTrue(RecipeText.sameFood("בצל", "בצל גדול קצוץ")); assertTrue(RecipeText.sameFood("Milk", "milk"))
        assertFalse(RecipeText.sameFood("חלב", "חלבון")); assertFalse(RecipeText.sameFood("תפוח אדמה", "תפוח עץ"))
    }
}
