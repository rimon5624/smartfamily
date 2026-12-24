package com.rimon.smartfamily

import com.rimon.smartfamily.data.db.BudgetEntryEntity
import com.rimon.smartfamily.smart.Anomalies
import com.rimon.smartfamily.smart.CardFile
import com.rimon.smartfamily.smart.Finance
import com.rimon.smartfamily.smart.WeekSummary
import com.rimon.smartfamily.ui.screens.unsorted
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class V31LogicTest {
    private fun d(s: String) = LocalDate.parse(s)
    private fun ms(s: String) = d(s).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    // ---------------------------------------------------------------- the card company's file
    @Test fun csvWithTitlesTotalsAndQuotes() {
        val t = "פירוט עסקאות לכרטיס המסתיים ב-1234\nתאריך עסקה,שם בית העסק,סכום עסקה,סכום חיוב,הערות\n" +
            "03/12/2026,\"סופר, מרכז\",₪ 120.50,₪ 120.50,\n5.12.26,חנות רהיטים,\"3,000.00\",300.00,תשלום 3 מתוך 10\n07/12/2026,זיכוי חנות,-50,-50.00 ₪,\nסה\"כ לחיוב,,,370.50,\n"
        val r = CardFile.parse(t.toByteArray())
        assertEquals(listOf("סופר, מרכז", "חנות רהיטים", "זיכוי חנות"), r.map { it.merchant })
        assertEquals(listOf(120.5, 300.0, -50.0), r.map { it.amount })
        assertEquals("1234", r[0].last4); assertEquals(3 to 10, r[1].installment to r[1].installments)
        assertEquals("payment 3 belongs two months later", d("2027-02-05"), r[1].budgetDate)
        // the same file saved by an older Hebrew program
        assertEquals(3, CardFile.parse(t.replace("₪", "").toByteArray(Charset.forName("windows-1255"))).size)
    }

    private fun xlsx(sheet: String, shared: String): ByteArray {
        val o = ByteArrayOutputStream()
        ZipOutputStream(o).use { z -> listOf("[Content_Types].xml" to "<Types/>", "xl/worksheets/sheet1.xml" to sheet, "xl/sharedStrings.xml" to shared).forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
        return o.toByteArray()
    }
    @Test fun excelWithSharedTextsDayNumbersAndGaps() {
        val shared = "<?xml version=\"1.0\"?><sst>" + listOf("תאריך\nרכישה", "שם בית עסק", "סכום עסקה", "מטבע חיוב", "סכום חיוב", "מאפייה", "חנות בחו&quot;ל", "$").joinToString("") { "<si><r><t>$it</t></r></si>" } + "</sst>"
        val sheet = "<?xml version=\"1.0\"?><worksheet><sheetData>" +
            "<row r=\"4\"><c r=\"A4\" t=\"s\"><v>0</v></c><c r=\"B4\" t=\"s\"><v>1</v></c><c r=\"C4\" t=\"s\"><v>2</v></c><c r=\"D4\" t=\"s\"><v>3</v></c><c r=\"E4\" t=\"s\"><v>4</v></c></row>" +
            "<row r=\"5\"><c r=\"A5\"><v>46357</v></c><c r=\"B5\" t=\"s\"><v>5</v></c><c r=\"E5\"><v>38.9</v></c></row>" +
            "<row r=\"6\"><c r=\"A6\" t=\"inlineStr\"><is><t>04-12-2026</t></is></c><c r=\"B6\" t=\"s\"><v>6</v></c><c r=\"D6\" t=\"s\"><v>7</v></c><c r=\"E6\"><v>20</v></c></row>" +
            "</sheetData></worksheet>"
        val r = CardFile.parse(xlsx(sheet, shared))
        assertEquals(listOf(d("2026-12-01"), d("2026-12-04")), r.map { it.date })
        assertEquals(listOf("מאפייה", "חנות בחו\"ל"), r.map { it.merchant }); assertEquals(38.9, r[0].amount, 0.001)
        assertEquals("ILS" to "USD", r[0].currency to r[1].currency)
    }
    @Test fun unreadableFiles() {
        assertTrue(runCatching { CardFile.parse(byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte())) }.exceptionOrNull().let { it is CardFile.Unreadable && it.oldExcel })
        assertTrue(CardFile.parse("שלום\nזה לא קובץ עסקאות".toByteArray()).isEmpty())
    }
    @Test fun eachBudgetEntryMatchesOneLine() {
        fun e(id: String, a: Double, day: String) = BudgetEntryEntity(id = id, familyId = "f", amount = a, note = "x", date = ms(day), createdBy = "u")
        fun r(a: Double, day: String) = CardFile.Row(d(day), "x", a) to a
        // two identical coffees, one of them already in the budget; one far away in time
        assertEquals(listOf(true, false, false), CardFile.pair(listOf(r(18.0, "2026-12-03"), r(18.0, "2026-12-03"), r(70.0, "2026-12-20")), listOf(e("1", 18.0, "2026-12-04"), e("2", 70.0, "2026-12-01")), ZoneId.systemDefault()))
    }

    // ---------------------------------------------------------------- the week and unusual charges
    private fun out(a: Double, day: String, cat: String = "food", note: String = "") = Finance.Entry(a, cat, note, d(day), false)

    @Test fun weekAgainstItsAverage() {
        val sat = d("2026-12-26")
        val e = listOf(out(400.0, "2026-12-21"), out(700.0, "2026-12-24", "clothes"), out(5000.0, "2026-12-22", "housing.mortgage"),
            out(300.0, "2026-12-15"), out(100.0, "2026-12-08", "clothes"), out(200.0, "2026-12-09"), out(999.0, "2026-12-27"))
        val w = WeekSummary.of(e, sat)!!
        assertEquals(1100.0, w.spent, 0.01); assertEquals(5000.0, w.fixed, 0.01); assertEquals(300.0, w.average, 0.01)
        assertEquals("clothes", w.top.first().first); assertEquals("clothes", w.unusual!!.first); assertEquals(50.0, w.unusual!!.third, 0.01)
        assertNull(WeekSummary.of(emptyList(), sat))
    }

    @Test fun oddCharges() {
        val today = d("2026-12-24")
        val e = listOf(
            out(39.9, "2026-10-10", "subscriptions", "מנוי סרטים"), out(39.9, "2026-11-10", "subscriptions", "מנוי סרטים"), out(49.9, "2026-12-10", "subscriptions", "מנוי סרטים"),
            out(300.0, "2026-10-12", "bills", "חשמל"), out(340.0, "2026-11-12", "bills", "חשמל"), out(620.0, "2026-12-12", "bills", "חשמל"),
            out(85.0, "2026-12-20", "food", "מסעדה"), out(85.0, "2026-12-20", "food", "מסעדה"),
            // ordinary shopping several times a month is never "unusual"
            out(100.0, "2026-10-01", "food", "סופר"), out(100.0, "2026-11-01", "food", "סופר"), out(100.0, "2026-11-08", "food", "סופר"), out(900.0, "2026-12-08", "food", "סופר"))
        val l = Anomalies.find(e, today)
        assertEquals(setOf("מנוי סרטים" to Anomalies.Kind.PRICE_UP, "חשמל" to Anomalies.Kind.HIGH, "מסעדה" to Anomalies.Kind.DOUBLE), l.map { it.title to it.kind }.toSet())
        assertEquals(39.9, l.first { it.kind == Anomalies.Kind.PRICE_UP }.before, 0.001)
        assertTrue("old ones are not repeated", Anomalies.find(e, d("2027-02-20")).isEmpty())
    }

    @Test fun oneAnswerForEachBusiness() {
        val now = ms("2026-12-24")
        fun e(id: String, note: String, a: Double, cat: String = "other", day: String = "2026-12-10") = BudgetEntryEntity(id = id, familyId = "f", amount = a, category = cat, note = note, date = ms(day), createdBy = "u")
        val l = unsorted(listOf(e("1", "חנות א", 10.0), e("2", "חנות א · תשלום 2/3", 20.0), e("3", "חנות ב", 100.0), e("4", "", 5.0), e("5", "", 6.0), e("6", "סופר", 9.0, "food"), e("7", "ישן", 9.0, day = "2026-01-01")), now)
        assertEquals(listOf("חנות ב" to 1, "חנות א" to 2, "" to 1, "" to 1), l.map { it.first to it.second.size })
    }
}
