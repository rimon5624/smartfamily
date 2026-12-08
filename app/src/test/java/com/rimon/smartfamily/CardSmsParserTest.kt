package com.rimon.smartfamily

import com.rimon.smartfamily.smart.CardSmsParser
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
        assertEquals("food", c.category)
    }

    @Test fun calStyleBusinessName() {
        val c = CardSmsParser.parse("כאל: בוצעה עסקה בכרטיסך המסתיים ב 5678 בבית העסק רמי לוי בסכום 230.50 ש״ח")!!
        assertEquals(230.50, c.amount, 0.001); assertEquals("רמי לוי", c.merchant); assertEquals("food", c.category)
    }

    @Test fun maxStyleWithThousands() {
        val c = CardSmsParser.parse("max: חיוב בכרטיס המסתיים ב-9012 אצל איקאה בסך 1,249.00 ₪")!!
        assertEquals(1249.0, c.amount, 0.001); assertEquals("איקאה", c.merchant); assertEquals("home", c.category)
    }

    @Test fun foreignCurrency() {
        val c = CardSmsParser.parse("Isracard: a purchase of $19.99 was made with your card ending in 4321 at Netflix")!!
        assertEquals("USD", c.currency); assertEquals(19.99, c.amount, 0.001); assertEquals("bills", c.category)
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
}
