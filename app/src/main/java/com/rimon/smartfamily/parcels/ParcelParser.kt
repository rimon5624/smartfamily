package com.rimon.smartfamily.parcels

import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What a message says about a parcel; every field may be empty. */
@Serializable
data class ParcelDetails(
    val store: String = "",
    val carrier: String = "",          // israel_post, cheetah, hfd, ups … or ""
    val place: String = "",            // pick-up point / branch / locker / shop name
    val address: String = "",
    val code: String = "",             // pick-up / locker code
    val recipient: String = "",
    val tracking: String = "",
    val deadline: String = "",         // dd/MM (as written, or worked out from "within 3 business days")
    val link: String = "",
    val note: String = "",
    val lat: Double? = null,
    val lng: Double? = null,
    val deadlineAt: Long? = null,      // 2.4: end of the last pick-up day (local time), when known
    val original: String = "",         // 2.4: the message as received (shown as plain text; links are never clickable)
)

data class Parsed(val relevant: Boolean, val confident: Boolean, val details: ParcelDetails, val links: List<String>, val score: Int)

/**
 * Recognises "your parcel is waiting for pick-up" messages (Hebrew and English) on the phone itself, and pulls out the
 * useful details. 2.4: works for any carrier — numbers made of digits only, "waiting at <place>, <address>",
 * "<number> from <store>", "within N business days", and the Israeli carriers by name or SMS sender.
 */
object ParcelParser {
    private val pickupWords = listOf(
        "לאיסוף", "איסוף", "לאסוף", "ממתין לך", "ממתינה לך", "ממתין לאיסוף", "ממתינה לאיסוף", "מחכה לך", "ממתין ב", "ממתינה ב", "מחכה ב",
        "הגיע לנקודת", "הגיעה לנקודת", "הגיע לסניף", "הגיעה לסניף", "הגיע ליחידת", "הגיע ללוקר", "הגיעה ללוקר", "בלוקר", "ללוקר",
        "נקודת חלוקה", "נקודת איסוף", "נקודת מסירה",
        "ready for pickup", "ready for pick-up", "ready for collection", "awaiting pickup", "awaiting collection", "pick up your", "collect your",
        "available for pickup", "in the locker", "parcel locker", "waiting for you at", "waiting at",
    )
    private val parcelWords = listOf("חבילה", "חבילתך", "החבילה", "משלוח", "המשלוח", "דבר דואר", "דבר הדואר", "פריט", "הזמנה", "ההזמנה", "parcel", "package", "shipment", "order", "delivery")
    private val inTransitOnly = listOf("יצא לדרך", "נשלח אליך", "בדרך אליך", "is on its way", "has shipped", "has been shipped", "out for delivery", "יגיע אליך")

    private const val ID = "([A-Z0-9][A-Z0-9-]{4,29})"
    private val s10 = Regex("\\b([A-Z]{2}\\d{9}[A-Z]{2})\\b")
    private val ups = Regex("\\b(1Z[0-9A-Z]{16})\\b")
    private val trackingLabel = Regex(
        "(?:(?:מספר|מס'|מס\\.)\\s*)?(?:ה?משלוח|ה?פריט|ה?חבילה|חבילתך|ה?הזמנה|הזמנתך|מעקב|דבר\\s*(?:ה)?דואר)\\s*(?:(?:מספר|מס'|מס\\.)\\s*)?[:#-]?\\s*$ID" +
            "|(?:tracking|shipment|parcel|package|order|consignment)\\s*(?:number|no\\.?|#|id)?\\s*[:#-]?\\s*$ID" +
            "|(?:מספר|מס')\\s*[:#]?\\s*(\\d{6,20})\\b",
        RegexOption.IGNORE_CASE,
    )
    private val codeLabel = Regex("(?:קוד(?:\\s*(?:ה)?איסוף|\\s*לאיסוף|\\s*פתיחה|\\s*(?:ה)?לוקר|\\s*אימות|\\s*שחרור)?|pickup\\s*code|pick-up\\s*code|locker\\s*code|code|PIN)\\s*[:#-]?\\s*([A-Z0-9]{3,10})\\b", RegexOption.IGNORE_CASE)
    private val placeLabel = Regex("(?:נקודת(?:\\s*ה)?\\s*(?:איסוף|חלוקה|מסירה)|סניף(?:\\s*הדואר)?|יחידת(?:\\s*ה)?דואר|לוקר|תיבת\\s*(?:ה)?איסוף|pick-?up\\s*point|locker|branch|store)\\s*[:-]?\\s*([^\\n,.;:]{2,60})", RegexOption.IGNORE_CASE)
    /** "ממתין ב החמניה, שד' רוטשילד 6 קרית מלאכי" · "הגיעה לנקודת האיסוף סופר יודה, הרצל 5 אשדוד" · "waiting at …". */
    private val waitingAt = Regex(
        "(?:ממתין|ממתינה|מחכה|נמצא|נמצאת|מוכן|מוכנה)\\s+(?:לך\\s+|לכם\\s+)?(?:לאיסוף\\s+)?(?:ב|אצל)\\s*([^\\n]{2,110})" +
            "|(?:הגיע|הגיעה|נמסר|נמסרה)\\s+(?:ל|אל\\s+)(?:נקודת\\s*ה?(?:איסוף|חלוקה|מסירה)\\s*)?([^\\n]{2,110})" +
            "|(?:waiting(?:\\s+for\\s+you)?|ready(?:\\s+for\\s+pick-?up)?|available)\\s+at\\s+([^\\n]{2,110})",
        RegexOption.IGNORE_CASE,
    )
    private val addressLabel = Regex("(?:כתובת|ברחוב|רחוב|רח'|address)\\s*[:-]?\\s*([^\\n;]{3,70})", RegexOption.IGNORE_CASE)
    private val streetStart = Regex("(?:^|\\s)(?:רחוב|רח'|שד'|שדרות|שד\\.|דרך|כיכר|סמטת|street|st\\.|road|rd\\.|ave)\\s", RegexOption.IGNORE_CASE)
    private val recipientLabel = Regex("(?:עבור|לכבוד|על שם|ע\"ש|נמען|למקבל|recipient|for)\\s*[:-]?\\s*([\\p{L}'\"-]{2,20}(?:\\s[\\p{L}'\"-]{2,20})?)", RegexOption.IGNORE_CASE)
    private val greeting = Regex("^\\s*(?:שלום|היי|הי|hello|hi|dear)\\s+([\\p{L}'\"-]{2,20}(?:\\s[\\p{L}'\"-]{2,20})?)\\s*[,!\\n]", RegexOption.IGNORE_CASE)
    private val deadlineLabel = Regex("(?:עד\\s*(?:ה|ל)?(?:תאריך)?|until|by|before)\\s*[:]?\\s*(\\d{1,2}[./]\\d{1,2}(?:[./]\\d{2,4})?)", RegexOption.IGNORE_CASE)
    private val withinDays = Regex("(?:תוך|בתוך|within)\\s*(\\d{1,2})\\s*(ימי\\s*עסקים|ימי\\s*עבודה|ימים|business\\s*days|working\\s*days|days)", RegexOption.IGNORE_CASE)
    /** "<number> מ<store> ב ממתין …" / "order 123 from Zara is waiting". */
    private val fromStore = Regex(
        "[A-Z0-9-]{5,30}\\s+מ-?\\s*([^\\n,.:!?]{2,40}?)\\s+(?:ב\\s+)?(?:ממתין|ממתינה|מחכה|נמצא|נמצאת|הגיע|הגיעה|מוכן|מוכנה)" +
            "|(?:חבילה|משלוח|הזמנה)\\s+מ-?\\s*([^\\n,.:!?\\d]{2,40}?)\\s+(?:ב\\s+)?(?:ממתין|ממתינה|מחכה|נמצא|נמצאת|הגיע|הגיעה)" +
            "|\\bfrom\\s+([A-Z][\\w&' .-]{1,30}?)\\s+(?:is|has|was)\\b",
        RegexOption.IGNORE_CASE,
    )
    val urlRegex = Regex("(?:https?://|www\\.)[^\\s<>\"']+|\\b[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.(?:co\\.il|org\\.il|gov\\.il|com|net|org|io|ly|me|to|info|xyz|top|link|site|online|shop|app|cc|club|icu|click|live)(?:/[^\\s<>\"']*)?", RegexOption.IGNORE_CASE)
    private val cutMarkers = listOf(" עד ", " עד-", " לשעות", " לפרטים", " לחץ", " לחצו", " קוד", " http", " www.", " until", " by ", " code", " מומלץ", " יש לאסוף", " ניתן לאסוף", " בין השעות", " שעות פתיחה")

    private val stores = listOf("AliExpress", "Amazon", "Shein", "Temu", "iHerb", "eBay", "Next", "Zara", "H&M", "Terminal X", "KSP", "Ivory", "Shufersal", "שופרסל", "Super-Pharm", "סופר-פארם", "Castro", "Fox", "Asos", "Etsy", "Factory 54", "Adika", "עדיקה", "Bug", "באג")

    private val caseSensitiveStores = setOf("Next", "Fox", "Bug")   // ordinary English words otherwise

    /** carrier key → names / SMS sender names. Order matters ("דואר שליחים" before "דואר"). */
    val carriers = listOf(
        "cheetah" to listOf("צ'יטה", "ציטה", "cheetah", "chita"),
        "hfd" to listOf("hfd", "המריץ", "e-post"),
        "boxit" to listOf("boxit", "בוקסיט"),
        "zigzag" to listOf("zigzag", "זיג זג", "זיגזג"),
        "orian" to listOf("orian", "אוריאן"),
        "ydm" to listOf("ydm"),
        "katz" to listOf("כץ שליחויות", "כץ לוגיסטיקה", "katz"),
        "sosna" to listOf("sosna", "סוסנה"),
        "doar_shlichim" to listOf("דואר שליחים"),
        "tamnon" to listOf("תמנון", "tamnon"),
        "mirage" to listOf("מיראז'", "mirage"),
        "exelot" to listOf("exelot", "אקסלוט"),
        "collectplus" to listOf("collectplus", "collect plus", "קולקט פלוס"),
        "yellow" to listOf("yellow box", "ילו בוקס", "yellowbox"),
        "israel_post" to listOf("דואר ישראל", "israel post", "israelpost", "דבר דואר", "יחידת הדואר", "סניף הדואר", "דואר"),
        "ups" to listOf("ups"), "dhl" to listOf("dhl"), "fedex" to listOf("fedex", "פדקס"),
        "amazon" to listOf("amazon", "אמזון"), "aliexpress" to listOf("aliexpress", "cainiao", "אלי אקספרס"),
    )
    private val carrierRegex = carriers.map { (k, keys) ->
        k to keys.map { w -> if (w.all { it.code < 128 }) Regex("(?<![a-z0-9])" + Regex.escape(w) + "(?![a-z0-9])", RegexOption.IGNORE_CASE) else Regex(Regex.escape(w)) }
    }

    /** One spelling for apostrophes / quotes / spaces so "צ׳יטה", "צ’יטה" and "צ'יטה" read the same. */
    fun normalize(s: String) = s.replace(' ', ' ').replace('׳', '\'').replace('’', '\'').replace('`', '\'').replace('״', '"').replace('“', '"').replace('”', '"')

    fun carrierOf(text: String, sender: String = ""): String {
        val t = normalize(text); val s = normalize(sender)
        // the SMS sender name is the strongest hint (e.g. "Cheetah", "HFD", "IsraelPost")
        carrierRegex.firstOrNull { (_, rs) -> rs.any { it.containsMatchIn(s) } }?.let { return it.first }
        return carrierRegex.firstOrNull { (_, rs) -> rs.any { it.containsMatchIn(t) } }?.first ?: ""
    }

    fun parse(text: String, sender: String = "", now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Parsed {
        val t = normalize(text)
        val low = t.lowercase()
        val hasPickup = pickupWords.any { low.contains(it.lowercase()) }
        val hasParcel = parcelWords.any { low.contains(it.lowercase()) }
        val transitOnly = !hasPickup && inTransitOnly.any { low.contains(it.lowercase()) }
        val links = urlRegex.findAll(t).map { it.value.trimEnd('.', ',', ')', '!', '?') }.filter { it.contains('.') }.distinct().toList()
        val noLinks = links.fold(t) { acc, l -> acc.replace(l, " ") }   // never read a number / place out of a link

        val tracking = (s10.find(noLinks)?.groupValues?.get(1) ?: ups.find(noLinks)?.groupValues?.get(1)
            ?: trackingLabel.findAll(noLinks).mapNotNull { m -> m.groupValues.drop(1).firstOrNull { it.isNotBlank() } }
                .firstOrNull { looksLikeTracking(it) } ?: "").uppercase().trimEnd('-')
        val code = codeLabel.findAll(noLinks).map { it.groupValues[1] }.firstOrNull { c -> c.any { it.isDigit() } && !c.equals(tracking, true) && !tracking.contains(c, true) } ?: ""

        var place = ""; var address = ""
        waitingAt.find(noLinks)?.let { m ->
            val raw = cut(m.groupValues.drop(1).first { it.isNotBlank() })
            val split = splitPlace(raw)
            place = split.first; address = split.second
        }
        if (place.isBlank()) place = placeLabel.find(noLinks)?.groupValues?.get(1)?.let { cut(it) }?.trimEnd('-', ' ')?.takeIf { it.length >= 2 } ?: ""
        if (address.isBlank()) address = addressLabel.find(noLinks)?.groupValues?.get(1)?.let { cut(it) }?.trimEnd('.', ',', ' ') ?: ""
        if (place.equals(address, true)) address = ""

        val recipient = (greeting.find(t) ?: recipientLabel.find(t))?.groupValues?.get(1)?.trim()
            ?.takeIf { r -> r.split(' ').none { it.lowercase() in setOf("pickup", "איסוף", "החבילה", "חבילה", "you", "your", "the") } } ?: ""
        val carrier = carrierOf(t, sender)
        val store = stores.firstOrNull { s ->
            val opts = if (s in caseSensitiveStores) emptySet() else setOf(RegexOption.IGNORE_CASE)
            Regex("(?<![\\p{L}0-9])" + Regex.escape(s) + "(?![\\p{L}0-9])", opts).containsMatchIn(noLinks)
        }
            ?: fromStore.find(noLinks)?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }?.trim()
                ?.takeIf { s -> s.length >= 2 && carrierOf(s).isBlank() && !s.contains("לאיסוף") }
            ?: ""

        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        var deadlineDate: LocalDate? = deadlineLabel.find(noLinks)?.groupValues?.get(1)?.let { dateOf(it, today) }
        if (deadlineDate == null) withinDays.find(noLinks)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: return@let
            val business = m.groupValues[2].let { it.contains("עסקים") || it.contains("עבודה") || it.contains("business", true) || it.contains("working", true) }
            deadlineDate = if (business) addBusinessDays(today, n) else today.plusDays(n.toLong())
        }
        val deadline = deadlineDate?.let { "%02d/%02d".format(it.dayOfMonth, it.monthValue) } ?: ""
        val deadlineAt = deadlineDate?.atTime(23, 59)?.atZone(zone)?.toInstant()?.toEpochMilli()

        var score = 0
        if (hasPickup) score += 3
        if (hasParcel) score += 2
        if (tracking.isNotBlank()) score += 2
        if (code.isNotBlank()) score += 2
        if (place.isNotBlank() || address.isNotBlank()) score += 1
        if (carrier.isNotBlank()) score += 1
        val relevant = hasPickup && !transitOnly && score >= 5
        val confident = relevant && score >= 7 && (code.isNotBlank() || tracking.isNotBlank())
        val d = ParcelDetails(store, carrier, place, address, code, recipient, tracking, deadline, links.firstOrNull().orEmpty(),
            deadlineAt = deadlineAt, original = text.trim().take(1000))
        return Parsed(relevant, confident, d, links, score)
    }

    /** A tracking / shipment number: has digits, is not a phone number, not a date, not a price. */
    fun looksLikeTracking(s: String): Boolean {
        val v = s.trimEnd('-')
        if (v.length < 5 || v.count { it.isDigit() } < 4) return false
        if (Regex("^0\\d{8,9}$").matches(v) || Regex("^(?:\\+?972|0)5\\d-?\\d{7}$").matches(v)) return false   // phone
        return true
    }

    private fun cut(s: String): String {
        var r = s
        cutMarkers.forEach { m -> r.indexOf(m, ignoreCase = true).takeIf { it > 0 }?.let { r = r.substring(0, it) } }
        // a sentence ends at ". " / "! " (but "שד'" and "רח'" keep their dots/apostrophes)
        Regex("[.!?](?:\\s|$)").find(r)?.let { r = r.substring(0, it.range.first) }
        return r.trim().trim(',', '-', ':', ' ', '.')
    }

    /** "החמניה,שד' רוטשילד 6 קרית מלאכי" → ("החמניה", "שד' רוטשילד 6 קרית מלאכי"). */
    fun splitPlace(raw: String): Pair<String, String> {
        val r = raw.trim()
        if (r.contains(',')) {
            val a = r.substringBefore(',').trim(); val b = r.substringAfter(',').trim().trim(',', ' ')
            return if (looksLikeAddress(a) && !looksLikeAddress(b)) "" to r else a to b
        }
        streetStart.find(r)?.let { m -> if (m.range.first > 1) return r.substring(0, m.range.first).trim() to r.substring(m.range.first).trim() }
        // "סניף הדואר הרצל 12 קריית מלאכי" → place "סניף הדואר", address "הרצל 12 קריית מלאכי"
        wordNumber.find(r)?.let { m -> return if (m.range.first > 1) r.substring(0, m.range.first).trim() to r.substring(m.range.first).trim() else "" to r }
        return r to ""
    }

    private val wordNumber = Regex("[\\p{L}'\"-]{2,}\\s+\\d{1,4}(?=\\s|$|,)")
    private fun looksLikeAddress(s: String) = streetStart.containsMatchIn(" $s") || Regex("\\p{L}{2,}\\s+\\d{1,4}(?:\\s|$)").containsMatchIn(s)

    fun addBusinessDays(from: LocalDate, n: Int): LocalDate {
        var d = from; var left = n
        while (left > 0) { d = d.plusDays(1); if (d.dayOfWeek != DayOfWeek.FRIDAY && d.dayOfWeek != DayOfWeek.SATURDAY) left-- }
        return d
    }

    /** "14/12" typed by hand → end of that day, or null. */
    fun deadlineAtOf(s: String, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Long? {
        val m = Regex("(\\d{1,2}[./]\\d{1,2}(?:[./]\\d{2,4})?)").find(s) ?: return null
        return dateOf(m.value, Instant.ofEpochMilli(now).atZone(zone).toLocalDate())?.atTime(23, 59)?.atZone(zone)?.toInstant()?.toEpochMilli()
    }

    private fun dateOf(s: String, today: LocalDate): LocalDate? = runCatching {
        val p = s.split('.', '/').map { it.toInt() }
        val y = when { p.size < 3 -> today.year; p[2] < 100 -> 2000 + p[2]; else -> p[2] }
        var d = LocalDate.of(y, p[1], p[0])
        if (p.size < 3 && d.isBefore(today.minusDays(60))) d = d.plusYears(1)   // "עד 05/01" written in December
        d
    }.getOrNull()

    /** Key that is the same for the same parcel in an SMS and an e-mail. */
    fun dedupKey(familyId: String, d: ParcelDetails): String {
        val basis = when {
            d.tracking.isNotBlank() -> "t:" + d.tracking.uppercase()
            d.code.isNotBlank() -> "c:" + d.code.uppercase() + "|" + d.place.lowercase().take(20)
            else -> return ""
        }
        val md = java.security.MessageDigest.getInstance("SHA-256").digest("$familyId|$basis".toByteArray())
        return md.take(12).joinToString("") { "%02x".format(it) }
    }
}
