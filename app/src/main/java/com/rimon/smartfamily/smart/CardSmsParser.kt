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
    // 2.6
    val kind: String = "CHARGE",        // CHARGE, STATEMENT (monthly total of a card), INCOME (salary / transfer in)
    val text: String = "",              // the message as received (kept encrypted on this phone)
    val sender: String = "",
    val installment: Int = 0,           // "payment 3 of 12" → 3
    val installments: Int = 0,          // → 12
    val rejectedAt: Long? = null,       // in "Rejected" since …
    val reason: String = "",            // USER (tapped "not to the budget") or RULE (an ignore rule)
    val auto: Boolean = false,          // added by a rule
    val entryId: String = "",           // the budget entry it became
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

    private val statementWords = listOf("סך החיוב", "סכום החיוב", "חיוב חודשי", "החיוב החודשי", "יחויב", "פירוט החיובים", "פירוט חיובים", "דף פירוט", "will be charged", "statement", "monthly charge", "total charge")
    private val incomeWords = listOf("הופקדה משכורת", "הופקדה לחשבונך משכורת", "זיכוי משכורת", "העברת משכורת", "משכורת בסך", "משכורת על סך", "הופקדו לחשבונך", "salary", "payroll")
    private val installmentsRe = Regex("(?:תשלום|installment)\\s*(\\d{1,2})\\s*(?:מתוך|מ-|of|/)\\s*(\\d{1,2})|(?:ב-?\\s*)?(\\d{1,2})\\s*תשלומים|in\\s*(\\d{1,2})\\s*installments", RegexOption.IGNORE_CASE)

    private fun amountOf(t: String): Pair<Double, String>? {
        val (amountText, cur) = amountAfter.find(t)?.let { it.groupValues[1] to it.groupValues[2] }
            ?: amountBefore.find(t)?.let { it.groupValues[2] to it.groupValues[1] } ?: return null
        val amount = amountText.replace(",", "").toDoubleOrNull()?.takeIf { it > 0 && it < 1_000_000 } ?: return null
        val currency = when (cur.lowercase()) { "$", "usd", "דולר" -> "USD"; "€", "eur", "יורו" -> "EUR"; "£", "gbp" -> "GBP"; else -> "ILS" }
        return amount to currency
    }

    fun parse(text: String, sender: String = "", at: Long = System.currentTimeMillis(), learned: Map<String, String> = emptyMap()): CardCharge? {
        val t = normalize(text)
        val low = t.lowercase()
        if (otp.any { low.contains(it) }) return null
        // 2.6: a salary (or other money in) from the bank
        if (incomeWords.any { low.contains(it) }) {
            val (amount, currency) = amountOf(t) ?: return null
            return CardCharge(at = at, amount = amount, currency = currency, merchant = "", category = "salary", kind = "INCOME", text = text.trim().take(1000), sender = sender)
        }
        if (declined.any { low.contains(it) }) return null
        val looksCard = cardWords.any { low.contains(it) } && (last4.containsMatchIn(t) || issuers.any { low.contains(it) || sender.lowercase().contains(it) })
        if (!looksCard) return null
        val (amount, currency) = amountOf(t) ?: return null
        val l4 = last4.find(t)?.groupValues?.get(1).orEmpty()
        // 2.6: the card's monthly total ("will be charged on 10/1") is not a new expense
        if (statementWords.any { low.contains(it) } && !Regex("אושרה עסקה|בוצעה עסקה|purchase", RegexOption.IGNORE_CASE).containsMatchIn(t))
            return CardCharge(at = at, amount = amount, currency = currency, last4 = l4, category = "", kind = "STATEMENT", text = text.trim().take(1000), sender = sender)
        val inst = installmentsRe.find(t)?.groupValues?.drop(1)?.mapNotNull { it.toIntOrNull() }.orEmpty()
        val (n, total) = when (inst.size) { 2 -> inst[0] to inst[1]; 1 -> 1 to inst[0]; else -> 0 to 0 }
        val merchant = merchantAt.findAll(t).mapNotNull { mt -> mt.groupValues.drop(1).firstOrNull { it.isNotBlank() }?.trim()?.trim('-', ':', ' ', '"') }
            .firstOrNull { m -> m.length >= 2 && issuers.none { m.equals(it, true) } && cardWords.none { m.lowercase().contains(it) } && !m.contains("המסתיים") }
            ?: ""
        return CardCharge(at = at, amount = amount, currency = currency, merchant = merchant, last4 = l4,
            category = categoryOf(merchant, learned), text = text.trim().take(1000), sender = sender,
            installment = if (total > 1) n.coerceIn(1, total) else 0, installments = if (total > 1) total else 0)
    }

    /** 2.6: business → "main.sub" category (see BudgetCats). Learned choices of this phone win. */
    private val categories = listOf(
        "health.pharm" to listOf("סופר פארם", "super-pharm", "superpharm", "בית מרקחת", "pharm", "be "),
        "food.delivery" to listOf("wolt", "וולט", "10bis", "תן ביס", "japanika delivery", "משלוחה"),
        "food.restaurant" to listOf("מסעדה", "פיצה", "קפה", "cafe", "restaurant", "mcdonald", "מקדונלד", "בורגר", "burger", "aroma", "ארומה", "גרג", "שווארמה", "סושי"),
        "food.super" to listOf("שופרסל", "רמי לוי", "ויקטורי", "יוחננוף", "אושר עד", "מחסני השוק", "טיב טעם", "יינות ביתן", "מגה", "קרפור", "carrefour", "am:pm", "סופר", "מכולת", "קצביה", "פירות", "ירקות", "shufersal", "rami levy", "victory", "yochananof", "osher ad", "חצי חינם", "קשת טעמים"),
        "food.bakery" to listOf("מאפה", "מאפיה", "bakery"),
        "car.fuel" to listOf("פז", "דלק", "סונול", "דור אלון", "ten ", "paz", "delek", "sonol", "yellow"),
        "car.parking" to listOf("חניה", "חניון", "פנגו", "pango", "cellopark", "סלופארק"),
        "car.tolls" to listOf("כביש 6", "כביש חוצה", "נתיב מהיר", "derech eretz"),
        "car.garage" to listOf("מוסך", "צמיגים", "garage", "טסט"),
        "transit" to listOf("רב קו", "רב-קו", "rav kav", "אגד", "egged", "דן ", "רכבת ישראל", "israel railways", "gett", "גט טקסי", "yango", "מוניות", "moovit"),
        "health.optics" to listOf("אופטיקה", "optic"),
        "health.dental" to listOf("שיניים", "dental", "דנטל"),
        "health.doctor" to listOf("מכבי", "כללית", "מאוחדת", "לאומית", "רופא", "מרפאה", "clinic"),
        "beauty" to listOf("מספרה", "קוסמטיקה", "ציפורניים", "salon", "beauty"),
        "kids.toys" to listOf("צעצועים", "toys", "כפר השעשועים", "שילב"),
        "kids.activities" to listOf("חוג", "קייטנה"),
        "education.books" to listOf("סטימצקי", "צומת ספרים", "ספרים", "books"),
        "education" to listOf("אוניברסיטה", "מכללה", "קורס", "udemy", "coursera"),
        "clothes" to listOf("קסטרו", "castro", "פוקס", "fox", "h&m", "zara", "זארה", "terminal x", "טרמינל", "גולף", "golf", "רנואר", "renuar", "נעליים", "shein", "next", "המשביר"),
        "home.furniture" to listOf("איקאה", "ikea", "רהיטים", "ביתילי", "עצמל", "furniture"),
        "home.electric" to listOf("ksp", "ivory", "באג", "bug", "מחסני חשמל", "אלקטרה", "שקם אלקטריק", "machsanei"),
        "home.diy" to listOf("ace", "הום סנטר", "home center", "טמבור", "כלי בית", "ניר בית"),
        "housing.vaad" to listOf("ועד בית"),
        "bills.electricity" to listOf("חברת החשמל", "חשמל", "electric company"),
        "bills.water" to listOf("תאגיד המים", "תאגיד מים", "מי אביבים", "מי שבע", "מי רמת גן", "הגיחון"),
        "bills.gas" to listOf("אמישראגז", "פזגז", "סופרגז", "גז "),
        "bills.arnona" to listOf("ארנונה", "עירייה", "עיריית", "מועצה"),
        "phone.internet" to listOf("בזק", "bezeq", "הוט", "hot ", "yes ", "סלקום tv", "partner tv"),
        "phone.mobile" to listOf("פרטנר", "partner", "סלקום", "cellcom", "פלאפון", "pelephone", "גולן", "golan", "הוט מובייל", "019", "012"),
        "subscriptions.streaming" to listOf("netflix", "spotify", "disney", "apple.com", "itunes", "google play", "youtube", "amazon prime", "סלקום tv"),
        "subscriptions.gym" to listOf("הולמס", "holmes", "גו אקטיב", "go active", "חדר כושר", "gym"),
        "insurance" to listOf("ביטוח", "insurance", "הראל", "מגדל", "כלל ביטוח", "הפניקס", "מנורה", "איילון", "ישיר", "aig", "שלמה ביטוח"),
        "vacation" to listOf("אל על", "el al", "ישראייר", "israir", "ארקיע", "arkia", "booking", "airbnb", "מלון", "hotel", "expedia", "ryanair", "wizz"),
        "fun.cinema" to listOf("סינמה", "cinema", "יס פלאנט", "קולנוע", "הופעה", "כרטיסים"),
        "fun.games" to listOf("steam", "playstation", "xbox", "nintendo"),
        "pets" to listOf("וטרינר", "vet", "zoo market", "זומרקט", "חיות", "pet"),
        "donations" to listOf("תרומה", "צדקה", "עמותה", "donation"),
    )
    fun categoryOf(merchant: String, learned: Map<String, String> = emptyMap()): String {
        learned[merchant.lowercase().trim()]?.let { return it }
        val m = " " + merchant.lowercase() + " "
        return categories.firstOrNull { (_, words) -> words.any { m.contains(it.lowercase()) } }?.first ?: "other"
    }
}

