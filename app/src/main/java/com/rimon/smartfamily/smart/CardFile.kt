package com.rimon.smartfamily.smart

import android.content.Context
import com.rimon.smartfamily.SmartFamilyApp
import com.rimon.smartfamily.data.db.BudgetEntryEntity
import com.rimon.smartfamily.sync.SyncScheduler
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.nio.charset.Charset
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory
import kotlin.math.abs

/**
 * 3.1: the monthly transactions file from the card company's site (Excel .xlsx or CSV) → what the budget is missing.
 * Read on the phone only. The columns are found by their titles, so files of different companies work.
 */
object CardFile {
    data class Row(val date: LocalDate, val merchant: String, val amount: Double, val currency: String = "ILS", val last4: String = "", val installment: Int = 0, val installments: Int = 0) {
        /** The month an installment belongs to: the purchase date moved on (payment 3 of 10 = two months later). */
        val budgetDate: LocalDate get() = if (installments > 1 && installment > 1) date.plusMonths(installment - 1L) else date
    }
    class Unreadable(val oldExcel: Boolean) : Exception()

    // ---------------------------------------------------------------- reading
    private const val MAX = 25_000_000

    fun parse(bytes: ByteArray): List<Row> {
        val table = when {
            bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() -> xlsx(bytes)
            bytes.size >= 4 && bytes[0] == 0xD0.toByte() && bytes[1] == 0xCF.toByte() -> throw Unreadable(true)   // Excel 97–2003
            bytes.size >= 4 && bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte() -> throw Unreadable(false)   // PDF
            else -> text(bytes).let { t -> if (t.contains("<table", true)) html(t) else csv(t) }
        }
        return rows(table)
    }

    private fun text(b: ByteArray): String {
        if (b.size > 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) return String(b, Charsets.UTF_16LE).removePrefix("\uFEFF")
        val utf = String(b, Charsets.UTF_8).removePrefix("\uFEFF")
        return if ('\uFFFD' in utf) String(b, Charset.forName("windows-1255")) else utf
    }

    fun csv(t: String): List<List<String>> {
        val head = t.lineSequence().take(15).joinToString("\n")
        val sep = listOf('\t', ';', ',').maxByOrNull { c -> head.count { it == c } } ?: ','
        val out = mutableListOf<List<String>>(); var row = mutableListOf<String>(); val cell = StringBuilder(); var quoted = false; var i = 0
        while (i < t.length) {
            val c = t[i]
            when {
                quoted && c == '"' && t.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                quoted && c == '"' -> quoted = false
                quoted -> cell.append(c)
                // a quote opens a field only at its start (ש"ח in the middle of a word is just text)
                c == '"' && cell.isBlank() -> { cell.clear(); quoted = true }
                c == sep -> { row += cell.toString(); cell.clear() }
                c == '\n' -> { row += cell.toString(); cell.clear(); out += row; row = mutableListOf() }
                c != '\r' -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row += cell.toString(); out += row }
        return out
    }

    private fun html(t: String): List<List<String>> = Regex("<tr.*?</tr>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).findAll(t).map { r ->
        Regex("<t[dh][^>]*>(.*?)</t[dh]>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).findAll(r.value).map {
            it.groupValues[1].replace(Regex("<[^>]+>"), " ").replace("&nbsp;", " ").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").trim()
        }.toList()
    }.toList()

    private fun xlsx(bytes: ByteArray): List<List<String>> {
        val files = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            var total = 0
            while (true) {
                val e = z.nextEntry ?: break
                if (e.name != "xl/sharedStrings.xml" && !(e.name.startsWith("xl/worksheets/") && e.name.endsWith(".xml"))) continue
                val buf = java.io.ByteArrayOutputStream(); val part = ByteArray(16_384)
                while (true) { val n = z.read(part); if (n < 0) break; total += n; if (total > MAX) throw Unreadable(false); buf.write(part, 0, n) }
                files[e.name] = buf.toByteArray()
            }
        }
        val shared = mutableListOf<String>()
        files["xl/sharedStrings.xml"]?.let { b -> sax(b, object : DefaultHandler() {
            val sb = StringBuilder(); var inT = false; var phonetic = false
            override fun startElement(u: String?, l: String?, q: String, a: Attributes) { when (q.substringAfter(':')) { "si" -> sb.clear(); "rPh" -> phonetic = true; "t" -> inT = !phonetic } }
            override fun characters(ch: CharArray, s: Int, n: Int) { if (inT) sb.append(ch, s, n) }
            override fun endElement(u: String?, l: String?, q: String) { when (q.substringAfter(':')) { "si" -> shared += sb.toString(); "t" -> inT = false; "rPh" -> phonetic = false } }
        }) }
        val out = mutableListOf<List<String>>()
        files.keys.filter { it.startsWith("xl/worksheets/") }.sorted().forEach { name -> sax(files[name]!!, object : DefaultHandler() {
            var row = mutableListOf<String>(); var col = 0; var type = ""; val sb = StringBuilder(); var take = false
            override fun startElement(u: String?, l: String?, q: String, a: Attributes) {
                when (q.substringAfter(':')) {
                    "row" -> row = mutableListOf()
                    "c" -> { type = a.getValue("t").orEmpty(); sb.clear(); col = a.getValue("r")?.takeWhile { it.isLetter() }?.fold(0) { x, c -> x * 26 + (c.uppercaseChar() - 'A' + 1) }?.minus(1) ?: row.size }
                    "v", "t" -> take = true
                }
            }
            override fun characters(ch: CharArray, s: Int, n: Int) { if (take) sb.append(ch, s, n) }
            override fun endElement(u: String?, l: String?, q: String) {
                when (q.substringAfter(':')) {
                    "v", "t" -> take = false
                    "c" -> if (col in 0..200) { while (row.size <= col) row += ""; row[col] = if (type == "s") shared.getOrNull(sb.toString().trim().toIntOrNull() ?: -1).orEmpty() else sb.toString() }
                    "row" -> out += row
                }
            }
        }) }
        return out
    }
    private fun sax(b: ByteArray, h: DefaultHandler) {
        if (String(b, 0, minOf(b.size, 1000), Charsets.UTF_8).contains("<!DOCTYPE", true)) throw Unreadable(false)
        SAXParserFactory.newInstance().newSAXParser().parse(ByteArrayInputStream(b), h)
    }

    // ---------------------------------------------------------------- understanding
    private data class Cols(val date: Int, val merchant: Int, val amount: Int, val currency: Int, val last4: Int, val notes: List<Int>)

    private fun clean(s: String) = s.replace(Regex("[\\s\\u00A0\\u200E\\u200F]+"), " ").trim()
    private fun cols(r: List<String>): Cols? {
        val h = r.map { clean(it).lowercase() }
        fun find(vararg names: String, not: String = "\u0000") = names.firstNotNullOfOrNull { n -> h.indexOfFirst { it.contains(n) && !it.contains(not) }.takeIf { it >= 0 } } ?: -1
        val date = find("תאריך עסקה", "תאריך רכישה", "תאריך העסקה", "תאריך", "date", not = "חיוב")
        val merchant = find("שם בית העסק", "שם בית עסק", "בית עסק", "בית העסק", "שם העסק", "merchant", "description", "תיאור")
        val amount = find("סכום חיוב", "סכום החיוב", "סכום לחיוב", "סכום בש\"ח", "סכום בשח", "charge amount", "סכום עסקה", "סכום העסקה", "סכום", "amount", not = "מטבע")
        if (date < 0 || merchant < 0 || amount < 0 || setOf(date, merchant, amount).size < 3) return null
        val notes = h.indices.filter { i -> listOf("הערות", "פירוט", "סוג עסקה", "סוג העסקה", "notes").any { h[i].contains(it) } }
        return Cols(date, merchant, amount, find("מטבע חיוב", "מטבע החיוב", "charge currency"), find("4 ספרות", "ספרות אחרונות", "מספר כרטיס", "card number"), notes)
    }

    fun rows(table: List<List<String>>): List<Row> {
        val out = mutableListOf<Row>(); var c: Cols? = null; var card = ""
        for (r in table) {
            // a file may hold several tables (cards, charges abroad), each with its own titles
            val next = cols(r)
            if (next != null) { c = next; continue }
            val line = r.joinToString(" ") { clean(it) }
            if (r.count { it.isNotBlank() } <= 3) Regex("(?:כרטיס|card)[^0-9]{0,40}?(?:\\D|^)(\\d{4})(?!\\d)|(?:המסתיים|מסתיים|ending)\\D{0,10}(\\d{4})(?!\\d)", RegexOption.IGNORE_CASE).find(line)?.let { m -> card = m.groupValues.drop(1).first { it.isNotBlank() } }
            val k = c ?: continue
            val date = date(clean(r.getOrNull(k.date).orEmpty())) ?: continue
            val merchant = clean(r.getOrNull(k.merchant).orEmpty())
            val raw = clean(r.getOrNull(k.amount).orEmpty())
            val amount = amount(raw) ?: continue
            if (merchant.isBlank() || merchant.startsWith("סה\"כ") || merchant.startsWith("סהכ") || amount == 0.0) continue
            val notes = k.notes.joinToString(" ") { clean(r.getOrNull(it).orEmpty()) }
            val inst = Regex("(?:תשלום|payment)\\s*(\\d{1,2})\\s*(?:מתוך|מ-?|of|/)\\s*(\\d{1,2})", RegexOption.IGNORE_CASE).find(notes)
            out += Row(date, merchant, amount, currency(raw + " " + clean(r.getOrNull(k.currency).orEmpty())),
                Regex("(\\d{4})$").find(clean(r.getOrNull(k.last4).orEmpty()))?.value ?: card, inst?.groupValues?.get(1)?.toInt() ?: 0, inst?.groupValues?.get(2)?.toInt() ?: 0)
        }
        return out
    }
    private fun currency(s: String) = when { "$" in s || "USD" in s || "דולר" in s -> "USD"; "€" in s || "EUR" in s || "אירו" in s || "יורו" in s -> "EUR"; "£" in s || "GBP" in s -> "GBP"; else -> "ILS" }

    fun date(s: String): LocalDate? {
        s.toDoubleOrNull()?.let { n -> return if (n in 36_526.0..73_050.0) LocalDate.of(1899, 12, 30).plusDays(n.toLong()) else null }   // Excel's day number
        Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})").find(s)?.let { m -> val (y, mo, d) = m.destructured; return runCatching { LocalDate.of(y.toInt(), mo.toInt(), d.toInt()) }.getOrNull() }
        Regex("^(\\d{1,2})[./-](\\d{1,2})[./-](\\d{4}|\\d{2})(?!\\d)").find(s)?.let { m -> val (d, mo, y) = m.destructured
            return runCatching { LocalDate.of(y.toInt().let { if (it < 100) 2000 + it else it }, mo.toInt(), d.toInt()) }.getOrNull() }
        return null
    }
    fun amount(s: String): Double? {
        val t = s.replace(Regex("[^0-9.,()\\-\u2212]"), "").replace('\u2212', '-').trim('.', ',')
        if (t.none { it.isDigit() }) return null
        val neg = t.contains('-') || (t.startsWith("(") && t.endsWith(")"))
        val n = t.replace(Regex("[()\\-]"), "").let { x -> if (Regex(",\\d{1,2}$").containsMatchIn(x) && '.' !in x) x.replace(',', '.') else x.replace(",", "") }.toDoubleOrNull() ?: return null
        return if (neg) -n else n
    }

    // ---------------------------------------------------------------- against the budget
    /** [known] = the budget already has it; [ils] = the amount in shekels (0 = no exchange rate now). */
    data class Match(val row: Row, val id: String, val name: String, val category: String, val ils: Double, val known: Boolean, val skip: Boolean)

    /** Pairs every line of the file with one entry of the budget: the same amount, up to 3 days apart. Each entry is used once. */
    fun pair(rows: List<Pair<Row, Double>>, entries: List<BudgetEntryEntity>, zone: ZoneId): List<Boolean> {
        val free = entries.filter { it.deletedAt == null && it.kind == "EXPENSE" }.map { it to Instant.ofEpochMilli(it.date).atZone(zone).toLocalDate() }.toMutableList()
        return rows.map { (r, ils) ->
            val tolerance = if (r.installments > 1) 1.0 else 0.05   // installments are rounded
            val hit = free.filter { (e, d) -> abs(e.amount - ils) <= tolerance && abs(java.time.temporal.ChronoUnit.DAYS.between(d, r.budgetDate)) <= 3 }
                .minByOrNull { (_, d) -> abs(java.time.temporal.ChronoUnit.DAYS.between(d, r.budgetDate)) }
            if (hit != null) free.remove(hit)
            hit != null
        }
    }

    private fun id(r: Row, n: Int) = "imp|" + MessageDigest.getInstance("SHA-256").digest("${r.date}|${r.merchant}|${r.amount}|${r.currency}|${r.installment}|$n".toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    suspend fun compare(c: Context, familyId: String, rows: List<Row>): List<Match> {
        val k = (c.applicationContext as SmartFamilyApp).container
        CardSpend.load(c)
        val learned = CardSpend.learned(c)
        val rates = rows.map { it.currency }.distinct().associateWith { Fx.rate(c, it) ?: 0.0 }
        val all = rows.map { it to Math.round(it.amount * rates[it.currency]!! * 100) / 100.0 }
        val inBudget = pair(all, k.db.budgetEntrys().allForFamily(familyId), ZoneId.systemDefault())
        val seen = HashMap<String, Int>()
        return all.mapIndexed { i, (r, ils) ->
            val n = seen.merge("${r.date}|${r.merchant}|${r.amount}|${r.installment}", 1, Int::plus)!!
            val key = id(r, n)
            val ch = CardSmsParser.applyAlias(CardCharge(at = 0L, amount = r.amount, currency = r.currency, merchant = r.merchant, raw = r.merchant, last4 = r.last4,
                category = CardSmsParser.categoryOf(r.merchant, learned)), CardSpend.aliases.value, learned)
            // imported before (also when it was deleted since): not offered again
            Match(r, key, ch.merchant, ch.category, ils, inBudget[i] || k.db.budgetEntrys().get(key) != null, CardSpend.ruleFor(ch.copy(ils = ils), CardSpend.rules.value)?.action == "IGNORE")
        }
    }

    /** Adds the chosen lines; charges that wait from SMS for the same purchases are settled with them. Returns the new entries. */
    suspend fun add(c: Context, familyId: String, list: List<Match>): List<String> {
        val k = (c.applicationContext as SmartFamilyApp).container
        val me = k.settings.current().userId
        val out = list.filter { it.ils != 0.0 }.map { m ->
            val at = m.row.budgetDate.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val note = m.name + if (m.row.installments > 1) " · " + c.getString(com.rimon.smartfamily.R.string.cs_installment, m.row.installment, m.row.installments) else ""
            BudgetEntryEntity(id = m.id, familyId = familyId, kind = "EXPENSE", amount = m.ils, category = m.category, note = note, date = at, payer = me, createdBy = me, dirty = true)
        }
        out.forEach { k.db.budgetEntrys().upsert(it) }
        CardSpend.settle(c, out.map { it.amount to it.date })
        SyncScheduler.requestSoon(c)
        return out.map { it.id }
    }
    suspend fun undo(c: Context, ids: List<String>) {
        val k = (c.applicationContext as SmartFamilyApp).container
        ids.forEach { id -> k.db.openHelper.writableDatabase.execSQL("UPDATE budget_entries SET deletedAt = ?, updatedAt = ?, dirty = 1 WHERE id = ?", arrayOf<Any>(System.currentTimeMillis(), System.currentTimeMillis(), id)) }
        k.db.invalidationTracker.refreshVersionsAsync()
        SyncScheduler.requestSoon(c)
    }
}
