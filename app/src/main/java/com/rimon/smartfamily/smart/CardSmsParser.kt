package com.rimon.smartfamily.smart

import kotlinx.serialization.Serializable
import java.util.UUID

/** One card charge read from an SMS, waiting for the user to add it to the budget. */
@Serializable
data class CardCharge(
    val id: String = UUID.randomUUID().toString(),
    val at: Long,
    val amount: Double,
    val currency: String = "ILS",       // ILS, USD, EUR, GBP
    val merchant: String = "",
    val last4: String = "",
    val category: String = "other",
    val familyId: String = "",
)

/**
 * 2.5: card-charge SMS (Isracard, Max, Cal, Amex, Diners, bank cards …) → a suggested budget expense.
 * Nothing is added by itself: each charge waits on the budget screen for "Add" or "Not mine".
 * One-time codes and declined / refund messages are never taken. Off until the user turns it on.
 */
object CardSmsParser {
    private val otp = listOf("קוד אימות", "קוד חד פעמי", "סיסמה חד פעמית", "סיסמא חד פעמית", "קוד הזדהות", "verification code", "one-time", "otp", "קוד לאישור")
    private val declined = listOf("נדחתה", "סורבה", "לא אושרה", "declined", "זיכוי", "החזר", "refund", "בוטלה", "ביטול עסקה")
    private val cardWords = listOf("כרטיס", "כרטיסך", "עסקה", "עסקת", "חיוב", "חויב", "רכישה", "card", "purchase", "charge", "transaction")
    private val issuers = listOf("ישראכרט", "isracard", "max", "מקס", "כאל", "cal", "אמריקן אקספרס", "american express", "amex", "דיינרס", "diners", "לאומי קארד", "visa", "ויזה", "mastercard", "מאסטרקארד")

    private const val NUM = "(\\d{1,3}(?:,\\d{3})*(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?)"
    private val amountAfter = Regex("(?:בסך|בסכום|סכום|על סך|סך|of|amount)?\\s*:?\\s*$NUM\\s*(ש\"ח|ש״ח|שח|₪|nis|ils|\\$|usd|eur|€|gbp|£|דולר|יורו)", RegexOption.IGNORE_CASE)
    private val amountBefore = Regex("(₪|\\$|€|£|nis|ils|usd|eur)\\s*$NUM", RegexOption.IGNORE_CASE)
    private val last4 = Regex("(?:המסתיים|המסתיימת|שמסתיים|ending(?: in)?|\\*{2,}|x{2,})\\s*(?:ב-?|ב\\s|in\\s)?\\s*(\\d{4})\\b", RegexOption.IGNORE_CASE)
    private val merchantAt = Regex(
        "(?:בבית\\s*(?:ה)?עסק|בבית העסק|בעסק|אצל|at|@)\\s*:?\\s*([^\\n,.;]{2,40}?)(?=\\s*(?:בסך|בסכום|סכום|על סך|ב-?\\s*\\d|\\d|on\\s|for\\s|$|[,.;]))" +
            "|(?:עסקה|רכישה|חיוב)\\s+(?:ב|אצל)-?\\s*([^\\n,.;\\d]{2,40}?)(?=\\s*(?:בסך|בסכום|סכום|על סך|\\d|[,.;]|$))" +
            "|\\d\\s*(?:ש\"ח|ש״ח|₪|שח)\\s+(?:ב|אצל)-?\\s*([^\\n,.;\\d]{2,40}?)(?=\\s*(?:[,.;]|ב-?\\d|$|\\s+(?:בתאריך|ב-\\d|מספר|לפרטים)))",
        RegexOption.IGNORE_CASE,
    )

    fun normalize(s: String) = s.replace('׳', '\'').replace('’', '\'').replace('״', '"').replace('“', '"').replace('”', '"')

    fun parse(text: String, sender: String = "", at: Long = System.currentTimeMillis()): CardCharge? {
        val t = normalize(text)
        val low = t.lowercase()
        if (otp.any { low.contains(it) } || declined.any { low.contains(it) }) return null
        val looksCard = cardWords.any { low.contains(it) } && (last4.containsMatchIn(t) || issuers.any { low.contains(it) || sender.lowercase().contains(it) })
        if (!looksCard) return null
        val (amountText, cur) = amountAfter.find(t)?.let { it.groupValues[1] to it.groupValues[2] }
            ?: amountBefore.find(t)?.let { it.groupValues[2] to it.groupValues[1] } ?: return null
        val amount = amountText.replace(",", "").toDoubleOrNull()?.takeIf { it > 0 && it < 1_000_000 } ?: return null
        val currency = when (cur.lowercase()) { "$", "usd", "דולר" -> "USD"; "€", "eur", "יורו" -> "EUR"; "£", "gbp" -> "GBP"; else -> "ILS" }
        val merchant = merchantAt.findAll(t).mapNotNull { mt -> mt.groupValues.drop(1).firstOrNull { it.isNotBlank() }?.trim()?.trim('-', ':', ' ', '"') }
            .firstOrNull { m -> m.length >= 2 && issuers.none { m.equals(it, true) } && cardWords.none { m.lowercase().contains(it) } && !m.contains("המסתיים") }
            ?: ""
        return CardCharge(at = at, amount = amount, currency = currency, merchant = merchant, last4 = last4.find(t)?.groupValues?.get(1).orEmpty(),
            category = categoryOf(merchant))
    }

    private val categories = listOf(
        "food" to listOf("שופרסל", "רמי לוי", "ויקטורי", "יוחננוף", "אושר עד", "מחסני השוק", "טיב טעם", "יינות ביתן", "מגה", "קרפור", "carrefour", "am:pm", "סופר", "מכולת", "מאפה", "קצביה", "פירות", "ירקות", "shufersal", "rami levy", "victory", "yochananof", "osher ad", "wolt", "וולט", "10bis", "תן ביס", "מסעדה", "פיצה", "קפה", "cafe", "restaurant", "mcdonald", "בורגר"),
        "car" to listOf("פז", "דלק", "סונול", "דור אלון", "ten", "yellow", "paz", "delek", "sonol", "חניה", "חניון", "פנגו", "pango", "cellopark", "סלופארק", "כביש 6", "מוסך", "צמיגים"),
        "health" to listOf("סופר פארם", "super-pharm", "superpharm", "be ", "בית מרקחת", "pharm", "מכבי", "כללית", "מאוחדת", "לאומית", "רופא", "אופטיקה"),
        "kids" to listOf("צעצועים", "toys", "כפר השעשועים", "שילב", "שוקולד", "גן ", "חוג"),
        "clothes" to listOf("קסטרו", "castro", "פוקס", "fox", "h&m", "zara", "זארה", "terminal x", "טרמינל", "גולף", "golf", "רנואר", "renuar", "נעליים", "shein", "next"),
        "home" to listOf("איקאה", "ikea", "ace", "הום סנטר", "home center", "טמבור", "כלי בית", "ksp", "ivory", "באג", "bug", "מחסני חשמל"),
        "bills" to listOf("חברת החשמל", "חשמל", "מים", "ארנונה", "בזק", "bezeq", "הוט", "hot", "yes", "פרטנר", "partner", "סלקום", "cellcom", "פלאפון", "pelephone", "גולן", "netflix", "spotify", "ביטוח"),
        "fun" to listOf("סינמה", "cinema", "יס פלאנט", "קולנוע", "פארק", "steam", "playstation", "xbox", "ספרים", "סטימצקי", "צומת ספרים"),
    )
    fun categoryOf(merchant: String): String {
        val m = " " + merchant.lowercase() + " "
        return categories.firstOrNull { (_, words) -> words.any { m.contains(it.lowercase()) } }?.first ?: "other"
    }
}

