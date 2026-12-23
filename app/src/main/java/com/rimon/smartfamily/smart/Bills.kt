package com.rimon.smartfamily.smart

import android.content.Context
import com.rimon.smartfamily.SmartFamilyApp
import com.rimon.smartfamily.data.db.BudgetEntryEntity
import com.rimon.smartfamily.data.db.RecurringPaymentEntity
import com.rimon.smartfamily.sync.SyncScheduler
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/** 2.8: "Paid" on a bill or a subscription — written into the budget once, and the next date moves on. */
object Bills {
    /** After this many days without "Paid" the date moves on by itself. */
    const val GRACE_DAYS = 10L
    private val zone get() = ZoneId.systemDefault()

    fun months(period: String) = when (period) { "YEAR" -> 12; "BIMONTH" -> 2; else -> 1 }
    fun step(d: LocalDate, period: String): LocalDate = d.plusMonths(months(period).toLong())
    fun category(p: RecurringPaymentEntity) = if (p.kind == "SUBSCRIPTION" && p.category == "bills") "subscriptions" else p.category.ifBlank { "bills" }

    /** An expense that already looks like this payment (from a card SMS, or a fixed monthly entry) — so it is not counted twice. */
    suspend fun already(c: Context, p: RecurringPaymentEntity, amount: Double): BudgetEntryEntity? {
        val k = (c.applicationContext as SmartFamilyApp).container
        val today = LocalDate.now(zone)
        return k.db.budgetEntrys().allForFamily(p.familyId).firstOrNull { looksPaid(it, p, amount, today.minusDays(GRACE_DAYS + 4), today) }
    }

    /** Does [e] look like the payment [p] — the same name and about the same amount since [from], or a fixed monthly entry? */
    fun looksPaid(e: BudgetEntryEntity, p: RecurringPaymentEntity, amount: Double, from: LocalDate, today: LocalDate): Boolean {
        if (e.kind != "EXPENSE" || e.deletedAt != null) return false
        val title = p.title.trim().lowercase()
        val note = e.note.lowercase()
        val same = title.isNotBlank() && (note.contains(title) || (note.length >= 3 && title.contains(note)))
        if (!same) return false
        val day = Instant.ofEpochMilli(e.date).atZone(zone).toLocalDate()
        return if (e.monthly) e.untilMonth.isBlank() || e.untilMonth >= today.toString().take(7)
        else !day.isBefore(from) && abs(e.amount - amount) <= amount * 0.15
    }

    /** [stale] = it was already paid (on another phone, or from an older notification): nothing was changed. */
    data class Paid(val before: RecurringPaymentEntity, val entryId: String?, val stale: Boolean = false)

    suspend fun pay(c: Context, p: RecurringPaymentEntity, amount: Double, record: Boolean): Paid {
        val k = (c.applicationContext as SmartFamilyApp).container
        val now = System.currentTimeMillis()
        val me = k.settings.current().userId
        // 2.9: [p] may be an old copy — if the date has already moved on, this payment was already marked
        val current = k.db.recurringPayments().get(p.id)
        if (current == null || current.deletedAt != null || current.nextDate != p.nextDate) return Paid(p, null, stale = true)
        // the same id on every phone: two parents who mark the same payment write one entry
        val id = if (record && amount > 0) "bill|${p.id}|${p.nextDate}" else null
        if (id != null) k.db.budgetEntrys().upsert(BudgetEntryEntity(id = id, familyId = p.familyId, kind = "EXPENSE", amount = amount, category = category(p),
            note = p.title, date = now, payer = me, createdBy = me, dirty = true))
        val limit = LocalDate.now(zone).minusDays(GRACE_DAYS)
        var next = step(runCatching { LocalDate.parse(p.nextDate) }.getOrDefault(LocalDate.now(zone)), p.period)
        while (next.isBefore(limit)) next = step(next, p.period)
        k.db.recurringPayments().upsert(current.copy(nextDate = next.toString(), updatedAt = now, dirty = true))
        SyncScheduler.requestSoon(c)
        return Paid(p, id)
    }

    suspend fun undo(c: Context, x: Paid) {
        if (x.stale) return
        val k = (c.applicationContext as SmartFamilyApp).container
        val now = System.currentTimeMillis()
        k.db.recurringPayments().upsert(x.before.copy(updatedAt = now, dirty = true))
        x.entryId?.let { id -> k.db.budgetEntrys().get(id)?.let { e -> k.db.budgetEntrys().upsert(e.copy(deletedAt = now, updatedAt = now, dirty = true)) } }
        SyncScheduler.requestSoon(c)
    }
}
