package com.rimon.smartfamily.smart

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.rimon.smartfamily.R
import com.rimon.smartfamily.SmartFamilyApp
import com.rimon.smartfamily.data.db.BudgetEntryEntity
import com.rimon.smartfamily.security.KeystoreCrypto
import com.rimon.smartfamily.sync.SyncScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** A card of this phone's owner (2.6): name, last 4 digits, billing day. */
@Serializable
data class CardInfo(val last4: String, val name: String = "", val billingDay: Int = 10, val limit: Double = 0.0)

/** "When a charge looks like this → do that" (2.6). Empty fields match anything. */
@Serializable
data class CardRule(
    val id: String = UUID.randomUUID().toString(),
    val last4: String = "",
    val merchant: String = "",          // contained in the business name (case-insensitive)
    val maxAmount: Double = 0.0,        // 0 = any amount
    val category: String = "",          // "" = the guessed category
    val action: String = "AUTO",        // AUTO (add by itself), ASK, IGNORE
)

/** A statement SMS: the monthly total of a card (2.6). */
@Serializable
data class CardStatement(val last4: String, val amount: Double, val at: Long, val text: String = "")

/** What was added to the budget from a card (for the billing-cycle totals). */
@Serializable
data class CardAdded(val last4: String, val amount: Double, val at: Long, val entryIds: List<String>, val auto: Boolean)

/**
 * Card charges / salaries from SMS → the family budget. Everything here stays on this phone, encrypted:
 * pending charges, rejected ones (60 days, can be restored), rules, cards, learned categories, statements.
 */
object CardSpend {
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val zone: ZoneId = ZoneId.systemDefault()

    private val _pending = MutableStateFlow<List<CardCharge>>(emptyList())
    val pending: StateFlow<List<CardCharge>> = _pending
    private val _rejected = MutableStateFlow<List<CardCharge>>(emptyList())
    val rejected: StateFlow<List<CardCharge>> = _rejected
    private val _cards = MutableStateFlow<List<CardInfo>>(emptyList())
    val cards: StateFlow<List<CardInfo>> = _cards
    private val _rules = MutableStateFlow<List<CardRule>>(emptyList())
    val rules: StateFlow<List<CardRule>> = _rules
    private val _statements = MutableStateFlow<List<CardStatement>>(emptyList())
    val statements: StateFlow<List<CardStatement>> = _statements
    private val _added = MutableStateFlow<List<CardAdded>>(emptyList())
    val added: StateFlow<List<CardAdded>> = _added
    private val _aliases = MutableStateFlow<List<MerchantAlias>>(emptyList())
    /** 2.8: fixed names for businesses. */
    val aliases: StateFlow<List<MerchantAlias>> = _aliases
    /** Budget entries that were deleted — they no longer count in a card's cycle (2.8). */
    private val _deleted = MutableStateFlow<Set<String>>(emptySet())
    val deleted: StateFlow<Set<String>> = _deleted

    private fun prefs(c: Context) = c.getSharedPreferences("sf_card_spend", Context.MODE_PRIVATE)
    fun enabled(c: Context) = prefs(c).getBoolean("on", false)
    fun setEnabled(c: Context, on: Boolean) = prefs(c).edit().putBoolean("on", on).apply()

    private fun crypto(c: Context): KeystoreCrypto = (c.applicationContext as SmartFamilyApp).container.crypto
    private fun <T> read(c: Context, key: String, s: KSerializer<T>, empty: T): T = runCatching { crypto(c).get(key)?.let { json.decodeFromString(s, it) } }.getOrNull() ?: empty
    private fun <T> write(c: Context, key: String, s: KSerializer<T>, v: T) = crypto(c).put(key, json.encodeToString(s, v))
    private val chargeList = ListSerializer(CardCharge.serializer())
    private val learnedSer = MapSerializer(String.serializer(), String.serializer())

    fun load(c: Context) {
        val now = System.currentTimeMillis()
        _pending.value = read(c, "card_pending", chargeList, emptyList()).filter { now - it.at < 45L * 86_400_000L }
        _rejected.value = read(c, "card_rejected", chargeList, emptyList()).filter { now - (it.rejectedAt ?: it.at) < 60L * 86_400_000L }
        _cards.value = read(c, "card_cards", ListSerializer(CardInfo.serializer()), emptyList())
        _rules.value = read(c, "card_rules", ListSerializer(CardRule.serializer()), emptyList())
        _statements.value = read(c, "card_statements", ListSerializer(CardStatement.serializer()), emptyList())
        _added.value = read(c, "card_added", ListSerializer(CardAdded.serializer()), emptyList()).filter { now - it.at < 400L * 86_400_000L }
        _aliases.value = read(c, "card_aliases", ListSerializer(MerchantAlias.serializer()), emptyList())
        // 2.8: messages that were read wrongly before (a link taken as the business) are read again, once
        if (!prefs(c).getBoolean("reread_28", false)) {
            prefs(c).edit().putBoolean("reread_28", true).apply()
            savePending(c, _pending.value.map { reread(c, it) })
            saveRejected(c, _rejected.value.map { reread(c, it) })
        }
    }
    private fun reread(c: Context, ch: CardCharge): CardCharge {
        if (ch.text.isBlank() || ch.kind != "CHARGE") return ch
        val n = CardSmsParser.parse(ch.text, ch.sender, ch.at, learned(c)) ?: return ch
        return if (n.merchant.isBlank()) ch.copy(last4 = n.last4.ifBlank { ch.last4 })
        else ch.copy(merchant = n.merchant, raw = n.raw, last4 = n.last4.ifBlank { ch.last4 }, category = if (ch.category == "other" || n.merchant != ch.merchant) n.category else ch.category)
    }
    /** Which entries were deleted from the budget; call before showing cycles. */
    suspend fun refreshDeleted(c: Context) { _deleted.value = (c.applicationContext as SmartFamilyApp).container.db.budgetEntrys().deletedIds().toSet() }

    // ---------------------------------------------------------------- 2.8 fixed names
    fun saveAliases(c: Context, l: List<MerchantAlias>) { write(c, "card_aliases", ListSerializer(MerchantAlias.serializer()), l); _aliases.value = l }

    /** What the app understands from a message: the charge with its fixed name, and the rule it falls under. */
    data class Reading(val charge: CardCharge, val alias: MerchantAlias?, val rule: CardRule?, val mine: Boolean)
    fun read(c: Context, text: String, sender: String = "", at: Long = System.currentTimeMillis()): Reading? {
        val ch0 = CardSmsParser.parse(text, sender, at, learned(c)) ?: return null
        val alias = if (ch0.kind == "CHARGE" || ch0.kind == "REFUND") CardSmsParser.aliasFor(ch0, _aliases.value) else null
        val ch = CardSmsParser.applyAlias(ch0, _aliases.value, learned(c))
        val mine = _cards.value.isEmpty() || ch.kind == "INCOME" || _cards.value.any { it.last4 == ch.last4 }
        return Reading(ch, alias, if (mine && (ch.kind == "CHARGE" || ch.kind == "REFUND")) ruleFor(ch, _rules.value) else null, mine)
    }

    /**
     * Saves a fixed name. It is used from the next message on, for the charges that wait now, and — with [existing] —
     * for entries already in the budget. Returns the budget entries as they were (for Undo).
     */
    suspend fun addAlias(c: Context, a: MerchantAlias, existing: Boolean): List<BudgetEntryEntity> = lock.withLock {
        load(c)
        saveAliases(c, _aliases.value.filterNot { it.id == a.id || it.contains.trim().equals(a.contains.trim(), true) } + a)
        savePending(c, _pending.value.map { CardSmsParser.applyAlias(it, listOf(a), learned(c)) })
        if (!existing) return@withLock emptyList()
        val k = (c.applicationContext as SmartFamilyApp).container
        val fam = k.settings.current().activeFamilyId
        val now = System.currentTimeMillis()
        val hit = k.db.budgetEntrys().allForFamily(fam).filter { e -> e.kind == "EXPENSE" && e.note.substringBefore(" · ").contains(a.contains.trim(), true) }
        hit.forEach { e ->
            val rest = e.note.substringAfter(" · ", "")
            k.db.budgetEntrys().upsert(e.copy(note = a.name + if (rest.isBlank()) "" else " · $rest", category = a.category.ifBlank { e.category }, updatedAt = now, dirty = true))
        }
        if (hit.isNotEmpty()) SyncScheduler.requestSoon(c)
        hit
    }
    private fun savePending(c: Context, l: List<CardCharge>) { val k = l.sortedByDescending { it.at }.take(80); write(c, "card_pending", chargeList, k); _pending.value = k }
    private fun saveRejected(c: Context, l: List<CardCharge>) { val k = l.sortedByDescending { it.rejectedAt ?: it.at }.take(150); write(c, "card_rejected", chargeList, k); _rejected.value = k }
    fun saveCards(c: Context, l: List<CardInfo>) { write(c, "card_cards", ListSerializer(CardInfo.serializer()), l); _cards.value = l }
    fun saveRules(c: Context, l: List<CardRule>) { write(c, "card_rules", ListSerializer(CardRule.serializer()), l); _rules.value = l }
    private fun saveStatements(c: Context, l: List<CardStatement>) { val k = l.sortedByDescending { it.at }.take(40); write(c, "card_statements", ListSerializer(CardStatement.serializer()), k); _statements.value = k }
    private fun saveAdded(c: Context, l: List<CardAdded>) { val k = l.sortedByDescending { it.at }.take(1500); write(c, "card_added", ListSerializer(CardAdded.serializer()), k); _added.value = k }

    /** 2.9: what a backup keeps from this phone's own (encrypted) store — cards, rules, fixed names, learned categories, waiting and rejected messages. */
    val BACKUP_KEYS = listOf("card_cards", "card_rules", "card_aliases", "card_learned", "card_statements", "card_added", "card_pending", "card_rejected", "parcel_review", "parcel_rejected", ShopPlaces.KEY)

    fun learned(c: Context): Map<String, String> = read(c, "card_learned", learnedSer, emptyMap())
    /** 2.6: the category chosen for a business is remembered for its next charges. */
    fun learn(c: Context, merchant: String, category: String) {
        if (merchant.isBlank() || category.isBlank()) return
        write(c, "card_learned", learnedSer, learned(c) + (merchant.lowercase().trim() to category))
    }

    /** The rule a charge falls under (the most specific first), or null. */
    fun ruleFor(ch: CardCharge, rules: List<CardRule>): CardRule? = rules.filter { r ->
        (r.last4.isBlank() || r.last4 == ch.last4) &&
            (r.merchant.isBlank() || ch.merchant.contains(r.merchant, ignoreCase = true) || ch.raw.contains(r.merchant, ignoreCase = true)) &&
            (r.maxAmount <= 0 || (if (ch.currency == "ILS") ch.amount else ch.ils.takeIf { it > 0 } ?: Double.MAX_VALUE) <= r.maxAmount)
    }.maxByOrNull { (if (it.last4.isNotBlank()) 2 else 0) + (if (it.merchant.isNotBlank()) 4 else 0) + (if (it.maxAmount > 0) 1 else 0) }

    /** From the SMS receiver. Returns true when the message was a card / salary / statement message. */
    suspend fun offer(c: Context, text: String, sender: String, at: Long): Boolean = lock.withLock {
        if (!enabled(c)) return false
        load(c)
        val ch0 = read(c, text, sender, at)?.charge ?: return false
        val fam = (c.applicationContext as SmartFamilyApp).container.settings.current().activeFamilyId
        val ch = withIls(c, ch0.copy(familyId = fam))
        if (ch.kind == "STATEMENT") {
            saveStatements(c, _statements.value + CardStatement(ch.last4, ch.amount, ch.at, ch.text))
            return true
        }
        // the same charge from two SIMs / a repeated SMS
        val dup = (_pending.value + _rejected.value).any { it.amount == ch.amount && it.kind == ch.kind && it.merchant == ch.merchant && kotlin.math.abs(it.at - ch.at) < 10 * 60_000L } ||
            _added.value.any { it.amount == value(ch) && kotlin.math.abs(it.at - ch.at) < 10 * 60_000L && it.last4 == ch.last4 }
        if (dup) return true
        val mine = _cards.value.isEmpty() || ch.kind == "INCOME" || _cards.value.any { it.last4 == ch.last4 }
        val rule = if (mine && (ch.kind == "CHARGE" || ch.kind == "REFUND")) ruleFor(ch, _rules.value) else null
        when (rule?.action) {
            "IGNORE" -> { saveRejected(c, _rejected.value + ch.copy(rejectedAt = System.currentTimeMillis(), reason = "RULE")); return true }
            "AUTO" -> {
                receiptOf(c, ch)?.let { r -> saveAdded(c, _added.value + CardAdded(ch.last4, value(ch), ch.at, listOf(r.id), auto = false)); return true }
                val cat = rule.category.ifBlank { ch.category }
                val ids = addToBudget(c, ch.copy(category = cat))
                if (ids.isNotEmpty()) {
                    saveAdded(c, _added.value + CardAdded(ch.last4, value(ch), ch.at, ids, auto = true))
                    notify(c, c.getString(R.string.cs_n_auto_title), c.getString(R.string.cs_n_auto_body, format(ch), ch.merchant.ifBlank { c.getString(R.string.cs_unknown_merchant) }),
                        id = 7302 + Math.floorMod(ch.id.hashCode(), 50),
                        action = c.getString(R.string.undo) to CardSpendReceiver.undoIntent(c, ch, ids))
                    return true
                }
            }
        }
        savePending(c, _pending.value + ch)
        if (ch.kind == "INCOME") notify(c, c.getString(R.string.cs_n_income_title), c.getString(R.string.cs_n_income_body, format(ch)), id = noteId(ch.id))
        else notify(c, c.getString(if (ch.kind == "REFUND") R.string.cs_n_refund_title else R.string.cs_n_title),
            c.getString(R.string.cs_n_body, format(ch), ch.merchant.ifBlank { c.getString(R.string.cs_unknown_merchant) }), id = noteId(ch.id))
        true
    }
    /** Each waiting charge has its own notification (2.8), removed once it is decided. */
    private fun noteId(id: String) = 8_000 + Math.floorMod(id.hashCode(), 800)
    private fun clearNote(c: Context, id: String) { runCatching { androidx.core.app.NotificationManagerCompat.from(c).cancel(noteId(id)) } }

    /** The amount for the budget, in shekels: a refund is negative; 0 = a foreign charge without a rate yet. */
    fun value(ch: CardCharge): Double = (if (ch.currency == "ILS") ch.amount else ch.ils) * (if (ch.kind == "REFUND") -1 else 1)
    private suspend fun withIls(c: Context, ch: CardCharge): CardCharge =
        if (ch.currency == "ILS" || ch.ils > 0) ch else ch.copy(ils = Fx.rate(c, ch.currency)?.let { Math.round(ch.amount * it * 100) / 100.0 } ?: 0.0)

    /**
     * Writes the charge into the family budget. "N installments" with the full price → one entry per month;
     * "installment k of N" → that installment only. Returns the new entry ids.
     */
    suspend fun addToBudget(c: Context, ch: CardCharge): List<String> {
        val k = (c.applicationContext as SmartFamilyApp).container
        val s = k.settings.current()
        val fam = ch.familyId.ifBlank { s.activeFamilyId }
        if (fam.isBlank()) return emptyList()
        val income = ch.kind == "INCOME"
        val total = value(ch)
        if (total == 0.0) return emptyList()   // a foreign charge whose rate is not known: the user types the amount
        val base = listOf(ch.merchant, if (ch.currency != "ILS") money(ch.amount, ch.currency) else "").filter { it.isNotBlank() }
        val ids = mutableListOf<String>()
        val start = Instant.ofEpochMilli(ch.at).atZone(zone)
        val spread = ch.installments > 1 && ch.installment <= 1
        val count = if (spread) ch.installments else 1
        val each = if (spread) Math.round(total / ch.installments * 100) / 100.0 else total
        for (i in 0 until count) {
            val id = UUID.randomUUID().toString()
            val n = if (spread) i + 1 else ch.installment
            val note = (base + listOfNotNull(if (ch.installments > 1) c.getString(R.string.cs_installment, n, ch.installments) else null)).joinToString(" · ")
            k.db.budgetEntrys().upsert(BudgetEntryEntity(id = id, familyId = fam, kind = if (income) "INCOME" else "EXPENSE", amount = each,
                category = if (income) "salary" else ch.category.ifBlank { "other" }, note = note, date = start.plusMonths(i.toLong()).toInstant().toEpochMilli(),
                payer = s.userId, createdBy = s.userId, forMonth = if (income) Finance.salaryMonthOf(start.toLocalDate()).toString() else "", dirty = true))
            ids += id
        }
        SyncScheduler.requestSoon(c)
        return ids
    }

    /**
     * 2.9: the entry a scanned receipt already made for this purchase (same amount, up to 2 days apart), if no other charge took it.
     * Its id starts with [RECEIPT].
     */
    const val RECEIPT = "rc-"
    private suspend fun receiptOf(c: Context, ch: CardCharge): BudgetEntryEntity? {
        if (ch.kind != "CHARGE" || ch.installments > 1) return null
        val k = (c.applicationContext as SmartFamilyApp).container
        val used = _added.value.flatMap { it.entryIds }.toSet()
        return k.db.budgetEntrys().allForFamily(ch.familyId.ifBlank { k.settings.current().activeFamilyId })
            .filter { it.id.startsWith(RECEIPT) && it.id !in used && samePurchase(it, value(ch), ch.at) }.minByOrNull { kotlin.math.abs(it.date - ch.at) }
    }
    fun samePurchase(e: BudgetEntryEntity, amount: Double, at: Long) = e.kind == "EXPENSE" && !e.monthly && e.deletedAt == null &&
        kotlin.math.abs(e.amount - amount) < 0.05 && kotlin.math.abs(e.date - at) <= 2 * 86_400_000L

    /** "Add to budget" on a pending charge (the category may have been changed → remembered for that business). */
    suspend fun approve(c: Context, id: String, category: String? = null, shekels: Double? = null): List<String> = lock.withLock {
        load(c)
        val ch = withIls(c, (_pending.value.firstOrNull { it.id == id } ?: return emptyList()).let { if (shekels != null) it.copy(ils = shekels) else it })
        val cat = category ?: ch.category
        if (cat != ch.category) learn(c, ch.merchant, cat)
        val receipt = receiptOf(c, ch)
        if (receipt != null) com.rimon.smartfamily.ui.Undo.offer(R.string.cs_receipt_there, R.string.receipt_add_anyway) {
            // "add anyway": two purchases that only look alike
            val more = addToBudget(c, ch.copy(category = cat))
            saveAdded(c, _added.value.filterNot { it.entryIds == listOf(receipt.id) } + CardAdded(ch.last4, value(ch), ch.at, more, auto = false))
        }
        val ids = receipt?.let { listOf(it.id) } ?: addToBudget(c, ch.copy(category = cat))
        if (ids.isNotEmpty()) {
            savePending(c, _pending.value.filterNot { it.id == id })
            clearNote(c, id)
            if (ch.kind != "INCOME") saveAdded(c, _added.value + CardAdded(ch.last4, value(ch), ch.at, ids, auto = false))
        }
        ids
    }

    /** 3.1: purchases that were just added from the card company's file — the same ones waiting from SMS are done with. */
    fun settle(c: Context, added: List<Pair<Double, Long>>) {
        load(c)
        val left = added.toMutableList()
        savePending(c, _pending.value.filterNot { ch ->
            val hit = left.firstOrNull { (a, at) -> kotlin.math.abs(a - value(ch)) < 0.05 && kotlin.math.abs(at - ch.at) <= 3 * 86_400_000L && ch.kind != "INCOME" }
            if (hit != null) { left.remove(hit); clearNote(c, ch.id) }
            hit != null
        })
    }

    fun setCategory(c: Context, id: String, category: String) {
        load(c)
        val ch = _pending.value.firstOrNull { it.id == id }
        if (ch != null) learn(c, ch.merchant, category)
        savePending(c, _pending.value.map { if (it.id == id) it.copy(category = category) else it })
    }

    /** "Not to the budget" → kept 60 days under "Rejected", from where it can be restored. */
    fun reject(c: Context, id: String) {
        load(c)
        val ch = _pending.value.firstOrNull { it.id == id } ?: return
        savePending(c, _pending.value.filterNot { it.id == id })
        clearNote(c, id)
        saveRejected(c, _rejected.value + ch.copy(rejectedAt = System.currentTimeMillis(), reason = "USER"))
    }
    fun restore(c: Context, id: String) {
        load(c)
        val ch = _rejected.value.firstOrNull { it.id == id } ?: return
        saveRejected(c, _rejected.value.filterNot { it.id == id })
        savePending(c, _pending.value + ch.copy(rejectedAt = null, reason = ""))
    }
    fun forget(c: Context, id: String) { load(c); saveRejected(c, _rejected.value.filterNot { it.id == id }) }
    fun clearRejected(c: Context) { saveRejected(c, emptyList()) }

    /** Undo of an automatic add: the entries are deleted and the charge waits again for a decision. */
    suspend fun undoAuto(c: Context, charge: CardCharge, entryIds: List<String>) = lock.withLock {
        val k = (c.applicationContext as SmartFamilyApp).container
        entryIds.forEach { id -> k.db.budgetEntrys().get(id)?.let { e -> k.db.budgetEntrys().upsert(e.copy(deletedAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis(), dirty = true)) } }
        load(c)
        saveAdded(c, _added.value.filterNot { a -> a.entryIds.any { it in entryIds } })
        savePending(c, _pending.value + charge.copy(auto = false))
        SyncScheduler.requestSoon(c)
    }

    // ---------------------------------------------------------------- billing cycles
    data class Cycle(val card: CardInfo, val from: LocalDate, val billing: LocalDate, val sum: Double, val statement: CardStatement?)

    fun cycles(today: LocalDate = LocalDate.now(zone)): List<Cycle> = _cards.value.map { card ->
        val (from, bill) = Finance.cycle(today, card.billingDay)
        // 2.8: of a purchase in installments only the one due in this cycle; what was deleted from the budget does not count
        val sum = _added.value.filter { it.last4 == card.last4 }.sumOf { a ->
            val day = Instant.ofEpochMilli(a.at).atZone(zone).toLocalDate()
            val each = a.amount / a.entryIds.size.coerceAtLeast(1)
            a.entryIds.withIndex().filter { (i, id) -> id !in _deleted.value && day.plusMonths(i.toLong()).let { !it.isBefore(from) && !it.isAfter(bill) } }.sumOf { each }
        }
        val st = _statements.value.filter { it.last4 == card.last4 && System.currentTimeMillis() - it.at < 25L * 86_400_000L }.maxByOrNull { it.at }
        Cycle(card, from, bill, sum, st)
    }

    /** Two days before a card's billing day: "≈ X will be charged". Called by the reminder worker. */
    suspend fun check(c: Context) {
        load(c)
        refreshDeleted(c)
        val today = LocalDate.now(zone)
        val p = prefs(c)
        val sent = SentLog.load(p, "sent")
        cycles(today).forEach { cy ->
            val key = "bill:${cy.card.last4}:${cy.billing}"
            if (today == cy.billing.minusDays(2) && key !in sent) {
                sent += key
                val amount = cy.statement?.amount ?: cy.sum
                if (amount > 0) notify(c, c.getString(R.string.cs_n_bill_title, cy.card.name.ifBlank { "…" + cy.card.last4 }),
                    c.getString(R.string.cs_n_bill_body, "%d/%d".format(cy.billing.dayOfMonth, cy.billing.monthValue), "₪" + "%,.0f".format(amount)), id = 7360 + Math.floorMod(cy.card.last4.hashCode(), 30))
            }
        }
        sent.save()
    }

    // ---------------------------------------------------------------- helpers
    private fun notify(c: Context, title: String, text: String, id: Int = 7301, action: Pair<String, PendingIntent>? = null) {
        if (android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(c, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val nm = c.getSystemService(android.app.NotificationManager::class.java)
        nm.createNotificationChannel(android.app.NotificationChannel("money", c.getString(R.string.mod_budget), android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(c, 7300,
            Intent(c, com.rimon.smartfamily.MainActivity::class.java).putExtra(com.rimon.smartfamily.MainActivity.EXTRA_ROUTE, "budget")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = androidx.core.app.NotificationCompat.Builder(c, "money").setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(text)
            .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true)
        action?.let { (label, pi) -> b.addAction(0, label, pi) }
        runCatching { androidx.core.app.NotificationManagerCompat.from(c).notify(id, b.build()) }
    }

    /** "₪41", or for a foreign charge "$50.00 ≈ ₪166". */
    fun format(ch: CardCharge): String = money(ch.amount, ch.currency) + if (ch.currency != "ILS" && ch.ils > 0) " ≈ " + money(ch.ils) else ""
    fun money(amount: Double, currency: String = "ILS"): String = when (currency) {
        "USD" -> "$" + "%.2f".format(amount); "EUR" -> "€" + "%.2f".format(amount); "GBP" -> "£" + "%.2f".format(amount)
        else -> "₪" + "%,.2f".format(amount).removeSuffix(".00")
    }
}

/** "Undo" on the "added automatically" notification. */
class CardSpendReceiver : BroadcastReceiver() {
    companion object {
        private const val CHARGE = "charge"; private const val IDS = "ids"
        fun undoIntent(c: Context, ch: CardCharge, ids: List<String>): PendingIntent = PendingIntent.getBroadcast(c, ch.id.hashCode(),
            Intent(c, CardSpendReceiver::class.java).setAction("com.rimon.smartfamily.card.UNDO")
                .putExtra(CHARGE, Json.encodeToString(CardCharge.serializer(), ch)).putExtra(IDS, ids.toTypedArray()),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
    override fun onReceive(context: Context, intent: Intent) {
        val ch = runCatching { Json.decodeFromString(CardCharge.serializer(), intent.getStringExtra(CHARGE).orEmpty()) }.getOrNull() ?: return
        val ids = intent.getStringArrayExtra(IDS)?.toList().orEmpty()
        runCatching { androidx.core.app.NotificationManagerCompat.from(context).cancel(7302 + Math.floorMod(ch.id.hashCode(), 50)) }
        val done = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { try { CardSpend.undoAuto(context.applicationContext, ch, ids) } finally { done.finish() } }
    }
}
