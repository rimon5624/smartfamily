package com.rimon.smartfamily.parcels

import kotlinx.serialization.Serializable

/** What a message says about a parcel; every field may be empty. */
@Serializable
data class ParcelDetails(
    val store: String = "",
    val carrier: String = "",          // israel_post, ups, dhl, fedex, amazon, aliexpress, other
    val place: String = "",            // pick-up point / branch / locker
    val address: String = "",
    val code: String = "",             // pick-up / locker code
    val recipient: String = "",
    val tracking: String = "",
    val deadline: String = "",         // as written ("12/12")
    val link: String = "",
    val note: String = "",
    val lat: Double? = null,
    val lng: Double? = null,
)

data class Parsed(val relevant: Boolean, val confident: Boolean, val details: ParcelDetails, val links: List<String>, val score: Int)

/**
 * 2.3: recognises "your parcel is waiting for pick-up" messages (Hebrew and English) on the phone itself, and pulls
 * out the useful details. Messages that are not about a parcel to collect are reported as not relevant and dropped.
 */
object ParcelParser {
    private val pickupWords = listOf(
        "לאיסוף", "איסוף", "ממתין לך", "ממתינה לך", "ממתין לאיסוף", "ממתינה לאיסוף", "מחכה לך", "הגיע לנקודת", "הגיעה לנקודת", "הגיע לסניף",
        "הגיעה לסניף", "הגיע ליחידת", "הגיע ללוקר", "הגיעה ללוקר", "בלוקר", "ללוקר", "נקודת חלוקה", "נקודת איסוף",
        "ready for pickup", "ready for pick-up", "ready for collection", "awaiting pickup", "awaiting collection", "pick up your", "collect your",
        "available for pickup", "in the locker", "parcel locker",
    )
    private val parcelWords = listOf("חבילה", "חבילתך", "החבילה", "משלוח", "המשלוח", "דבר דואר", "דבר הדואר", "פריט", "הזמנה", "ההזמנה", "parcel", "package", "shipment", "order", "delivery")
    private val inTransitOnly = listOf("יצא לדרך", "נשלח אליך", "בדרך אליך", "is on its way", "has shipped", "has been shipped", "out for delivery", "יגיע אליך")

    private val s10 = Regex("\\b([A-Z]{2}\\d{9}[A-Z]{2})\\b")
    private val ups = Regex("\\b(1Z[0-9A-Z]{16})\\b")
    private val trackingLabel = Regex("(?:מספר|מס'|מס׳)\\s*(?:המשלוח|משלוח|הפריט|פריט|החבילה|חבילה|מעקב)\\s*[:：#-]?\\s*([A-Z0-9][A-Z0-9-]{5,29})|tracking\\s*(?:number|no\\.?|#)?\\s*[:：#-]?\\s*([A-Z0-9][A-Z0-9-]{5,29})", RegexOption.IGNORE_CASE)
    private val codeLabel = Regex("(?:קוד(?:\\s*(?:ה)?איסוף|\\s*לאיסוף|\\s*פתיחה|\\s*(?:ה)?לוקר|\\s*אימות)?|pickup\\s*code|pick-up\\s*code|locker\\s*code|code|PIN)\\s*[:：#-]?\\s*([A-Z0-9]{3,10})\\b", RegexOption.IGNORE_CASE)
    private val placeLabel = Regex("(?:נקודת(?:\\s*ה)?\\s*(?:איסוף|חלוקה)|סניף(?:\\s*הדואר)?|יחידת(?:\\s*ה)?דואר|לוקר|תיבת\\s*(?:ה)?איסוף|pick-?up\\s*point|locker|branch|store)\\s*[:：-]?\\s*([^\\n,.;:]{2,60})", RegexOption.IGNORE_CASE)
    private val addressLabel = Regex("(?:כתובת|ברחוב|רחוב|רח'|רח׳|address)\\s*[:：-]?\\s*([^\\n;]{3,70})", RegexOption.IGNORE_CASE)
    private val recipientLabel = Regex("(?:עבור|לכבוד|על שם|ע\"ש|ע״ש|נמען|למקבל|recipient|for)\\s*[:：-]?\\s*([\\p{L}'\"׳״-]{2,20}(?:\\s[\\p{L}'\"׳״-]{2,20})?)", RegexOption.IGNORE_CASE)
    private val greeting = Regex("^\\s*(?:שלום|היי|הי|hello|hi|dear)\\s+([\\p{L}'\"׳״-]{2,20}(?:\\s[\\p{L}'\"׳״-]{2,20})?)\\s*[,!\\n]", RegexOption.IGNORE_CASE)
    private val deadlineLabel = Regex("(?:עד\\s*(?:ל)?(?:תאריך)?|until|by|before)\\s*[:：]?\\s*(\\d{1,2}[./]\\d{1,2}(?:[./]\\d{2,4})?)", RegexOption.IGNORE_CASE)
    val urlRegex = Regex("(?:https?://|www\\.)[^\\s<>\"'״]+|\\b[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.(?:co\\.il|org\\.il|gov\\.il|com|net|org|io|ly|me|to|info|xyz|top|link|site|online|shop|app|cc|club|icu|click|live)(?:/[^\\s<>\"'״]*)?", RegexOption.IGNORE_CASE)

    private val stores = listOf("AliExpress", "Amazon", "Shein", "Temu", "iHerb", "eBay", "Next", "Zara", "H&M", "Terminal X", "KSP", "Ivory", "Shufersal", "שופרסל", "Super-Pharm", "סופר-פארם", "Castro", "Fox", "Asos", "Etsy")
    private val carriers = listOf(
        "israel_post" to listOf("דואר ישראל", "israel post", "israelpost", "דבר דואר", "יחידת הדואר", "סניף הדואר", "דואר"),
        "ups" to listOf("ups"), "dhl" to listOf("dhl"), "fedex" to listOf("fedex", "פדקס"),
        "amazon" to listOf("amazon", "אמזון"), "aliexpress" to listOf("aliexpress", "cainiao", "אלי אקספרס"),
    )

    fun parse(text: String, sender: String = ""): Parsed {
        val t = text.replace(' ', ' ')
        val low = t.lowercase()
        val hasPickup = pickupWords.any { low.contains(it.lowercase()) }
        val hasParcel = parcelWords.any { low.contains(it.lowercase()) }
        val transitOnly = !hasPickup && inTransitOnly.any { low.contains(it.lowercase()) }

        val tracking = s10.find(t)?.groupValues?.get(1) ?: ups.find(t)?.groupValues?.get(1)
            ?: trackingLabel.find(t)?.let { m -> m.groupValues.drop(1).firstOrNull { it.isNotBlank() } } ?: ""
        val code = codeLabel.findAll(t).map { it.groupValues[1] }.firstOrNull { c -> c.any { it.isDigit() } && c != tracking && !tracking.contains(c) } ?: ""
        val place = placeLabel.find(t)?.groupValues?.get(1)?.trim()?.trimEnd('-', ' ')?.takeIf { it.length >= 2 && !it.startsWith("http") } ?: ""
        val address = addressLabel.find(t)?.groupValues?.get(1)?.trim()?.substringBefore(" http")?.trimEnd('.', ',', ' ') ?: ""
        val recipient = (greeting.find(t) ?: recipientLabel.find(t))?.groupValues?.get(1)?.trim()
            ?.takeIf { r -> r.split(' ').none { it.lowercase() in setOf("pickup", "איסוף", "החבילה", "חבילה", "you", "your", "the") } } ?: ""
        val deadline = deadlineLabel.find(t)?.groupValues?.get(1) ?: ""
        val links = urlRegex.findAll(t).map { it.value.trimEnd('.', ',', ')', '!', '?') }.filter { it.contains('.') }.distinct().toList()
        val carrier = carriers.firstOrNull { (_, keys) -> keys.any { low.contains(it) || sender.lowercase().contains(it) } }?.first ?: ""
        val store = stores.firstOrNull { low.contains(it.lowercase()) } ?: ""

        var score = 0
        if (hasPickup) score += 3
        if (hasParcel) score += 2
        if (tracking.isNotBlank()) score += 2
        if (code.isNotBlank()) score += 2
        if (place.isNotBlank() || address.isNotBlank()) score += 1
        if (carrier.isNotBlank()) score += 1
        val relevant = hasPickup && !transitOnly && score >= 5
        val confident = relevant && score >= 7 && (code.isNotBlank() || tracking.isNotBlank())
        return Parsed(relevant, confident, ParcelDetails(store, carrier, place, address, code, recipient, tracking, deadline, links.firstOrNull().orEmpty()), links, score)
    }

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
