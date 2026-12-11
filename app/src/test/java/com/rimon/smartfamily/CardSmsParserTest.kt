package com.rimon.smartfamily

import com.rimon.smartfamily.smart.CardSmsParser
import com.rimon.smartfamily.smart.Finance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** 2.5 — the messages below were written by me in the usual structure of Israeli card-charge SMS (not received messages). */
class CardSmsParserTest {
    @Test fun isracardStyle() {
        val c = CardSmsParser.parse("ישראכרט: אושרה עסקה בכרטיס המסתיים ב-1234 בסך 45.90 ש\"ח בשופרסל דיל קרית מלאכי.")
        assertNotNull(c); c!!
        assertEquals(45.90, c.amount, 0.001); assertEquals("1234", c.last4); assertEquals("ILS", c.currency)
        assertEquals("food.super", c.category)
    }

    @Test fun calStyleBusinessName() {
        val c = CardSmsParser.parse("כאל: בוצעה עסקה בכרטיסך המסתיים ב 5678 בבית העסק רמי לוי בסכום 230.50 ש״ח")!!
        assertEquals(230.50, c.amount, 0.001); assertEquals("רמי לוי", c.merchant); assertEquals("food", Finance.mainCat(c.category))
    }

    @Test fun maxStyleWithThousands() {
        val c = CardSmsParser.parse("max: חיוב בכרטיס המסתיים ב-9012 אצל איקאה בסך 1,249.00 ₪")!!
        assertEquals(1249.0, c.amount, 0.001); assertEquals("איקאה", c.merchant); assertEquals("home.furniture", c.category)
    }

    @Test fun foreignCurrency() {
        val c = CardSmsParser.parse("Isracard: a purchase of $19.99 was made with your card ending in 4321 at Netflix")!!
        assertEquals("USD", c.currency); assertEquals(19.99, c.amount, 0.001); assertEquals("subscriptions.streaming", c.category)
    }

    @Test fun oneTimeCodesAndDeclinesAreIgnored() {
        assertNull(CardSmsParser.parse("קוד אימות לעסקה בכרטיס המסתיים ב-1234: 482910"))
        assertNull(CardSmsParser.parse("עסקה בכרטיס המסתיים ב-1234 בסך 80 ש\"ח נדחתה"))
        assertNull(CardSmsParser.parse("זיכוי בכרטיס המסתיים ב-1234 בסך 80 ש\"ח"))
    }

    @Test fun ordinaryMessagesAreIgnored() {
        assertNull(CardSmsParser.parse("שלום, החבילה שלך ממתינה לאיסוף בסניף הדואר"))
        assertNull(CardSmsParser.parse("המחיר היום 20 ש\"ח בלבד"))   // no card words
    }

    // ---- 2.6
    @Test fun originalTextIsKept() {
        val msg = "ישראכרט: אושרה עסקה בכרטיס המסתיים ב-1234 בסך 45.90 ש\"ח בשופרסל."
        assertEquals(msg, CardSmsParser.parse(msg, sender = "Isracard")!!.text)
    }

    @Test fun salaryIsIncome() {
        val c = CardSmsParser.parse("בנק לאומי: הופקדה לחשבונך משכורת בסך 12,450.00 ש\"ח")!!
        assertEquals("INCOME", c.kind); assertEquals(12450.0, c.amount, 0.001)
    }

    @Test fun monthlyStatementIsNotAnExpense() {
        val c = CardSmsParser.parse("מקס: סך החיוב בכרטיס המסתיים ב-9012 לתאריך 10/01 הוא 4,312.40 ש\"ח")!!
        assertEquals("STATEMENT", c.kind); assertEquals("9012", c.last4); assertEquals(4312.40, c.amount, 0.001)
    }

    @Test fun installments() {
        val c = CardSmsParser.parse("כאל: בוצעה עסקה בכרטיסך המסתיים ב 5678 בבית העסק איקאה בסכום 3,600 ש\"ח ב-12 תשלומים")!!
        assertEquals(12, c.installments); assertEquals(1, c.installment)
        val d = CardSmsParser.parse("ישראכרט: חיוב בכרטיס המסתיים ב-1234 תשלום 3 מתוך 10 בסך 120 ש\"ח אצל KSP")!!
        assertEquals(3, d.installment); assertEquals(10, d.installments)
    }

    @Test fun learnedCategoryWins() {
        assertEquals("kids.toys", CardSmsParser.categoryOf("רמי לוי", mapOf("רמי לוי" to "kids.toys")))
    }
}
