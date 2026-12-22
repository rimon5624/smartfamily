package com.rimon.smartfamily.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rimon.smartfamily.R
import com.rimon.smartfamily.SmartFamilyApp
import com.rimon.smartfamily.data.db.BudgetEntryEntity
import com.rimon.smartfamily.data.db.IncomeSourceEntity
import com.rimon.smartfamily.data.db.MortgageTrackEntity
import com.rimon.smartfamily.data.db.PlannedExpenseEntity
import com.rimon.smartfamily.data.db.RecurringPaymentEntity
import com.rimon.smartfamily.smart.Finance
import com.rimon.smartfamily.sync.SyncScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** 2.6 money tools: analysis, planned one-off expenses, mortgage, incomes & maaser, card cycles. */
class FinanceViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as SmartFamilyApp).container
    private val ctx = app
    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 4)
    val messages = _messages.asSharedFlow()
    val zone: ZoneId = ZoneId.systemDefault()

    private fun launchSafe(block: suspend () -> Unit) = viewModelScope.launch {
        try { block() } catch (e: Exception) { _messages.tryEmit(UiMessage.Text(e.message ?: e.javaClass.simpleName)) }
    }
    private fun now() = System.currentTimeMillis()
    private fun changed() = SyncScheduler.requestSoon(ctx)

    fun entries(familyId: String) = c.db.budgetEntrys().observeForFamily(familyId)
    fun planned(familyId: String) = c.db.plannedExpenses().observeSorted(familyId)
    fun tracks(familyId: String) = c.db.mortgageTracks().observeSorted(familyId)
    fun incomes(familyId: String) = c.db.incomeSources().observeSorted(familyId)
    fun bills(familyId: String) = c.db.recurringPayments().observeForFamily(familyId)
    fun members(familyId: String) = c.families.observeMembers(familyId)

    fun toFinance(e: BudgetEntryEntity) = Finance.Entry(e.amount, e.category, e.note, Instant.ofEpochMilli(e.date).atZone(zone).toLocalDate(), e.kind == "INCOME", e.monthly, e.forMonth, e.payer, e.untilMonth)

    // ---------------------------------------------------------------- planned one-off expenses
    fun newPlanned(familyId: String, userId: String, parentId: String = "") =
        PlannedExpenseEntity(id = UUID.randomUUID().toString(), familyId = familyId, title = "", parentId = parentId, createdBy = userId)
    fun savePlanned(p: PlannedExpenseEntity) = launchSafe { c.db.plannedExpenses().upsert(p.copy(updatedAt = now(), dirty = true)); changed() }
    fun deletePlanned(p: PlannedExpenseEntity) = launchSafe {
        c.db.plannedExpenses().upsert(p.copy(deletedAt = now(), updatedAt = now(), dirty = true)); changed()
        Undo.offer(R.string.undo_deleted) { c.db.plannedExpenses().upsert(p.copy(deletedAt = null, updatedAt = now(), dirty = true)) }
    }
    fun addSaving(p: PlannedExpenseEntity, amount: Double) = savePlanned(p.copy(saved = (p.saved + amount).coerceAtLeast(0.0)))

    /** Done: the real amount goes into the budget of this month (category of the plan). */
    fun markDone(p: PlannedExpenseEntity, actual: Double, userId: String) = launchSafe {
        val t = now()
        c.db.plannedExpenses().upsert(p.copy(status = "DONE", actual = actual, doneAt = t, updatedAt = t, dirty = true))
        val income = Finance.isIncomeCat(p.category)
        if (actual > 0) c.db.budgetEntrys().upsert(BudgetEntryEntity(id = UUID.randomUUID().toString(), familyId = p.familyId, kind = if (income) "INCOME" else "EXPENSE", amount = actual,
            category = p.category, note = p.title, date = t, payer = userId, createdBy = userId, dirty = true))
        changed()
        _messages.tryEmit(UiMessage.Res(if (income) R.string.pl_received_msg else R.string.pl_done_msg))
    }

    // ---------------------------------------------------------------- mortgage
    fun newTrack(familyId: String, userId: String) = MortgageTrackEntity(id = UUID.randomUUID().toString(), familyId = familyId, name = "",
        balanceDate = LocalDate.now(zone).toString(), createdBy = userId)
    fun saveTrack(t: MortgageTrackEntity) = launchSafe {
        val withCpi = if (t.kind.endsWith("_CPI") && t.cpiBase <= 0 && cpi.value != null) t.copy(cpiBase = cpi.value!!) else t
        c.db.mortgageTracks().upsert(withCpi.copy(updatedAt = now(), dirty = true)); changed()
    }
    fun deleteTrack(t: MortgageTrackEntity) = launchSafe {
        c.db.mortgageTracks().upsert(t.copy(deletedAt = now(), updatedAt = now(), dirty = true)); changed()
        Undo.offer(R.string.undo_deleted) { c.db.mortgageTracks().upsert(t.copy(deletedAt = null, updatedAt = now(), dirty = true)) }
    }

    /** The track as of today: prime added, CPI applied, payments since the balance date rolled forward. */
    fun current(t: MortgageTrackEntity): Finance.Track {
        val rate = if (t.kind == "PRIME") (prime.value ?: 0.0) + t.rate else t.rate
        val bal = if (t.kind.endsWith("_CPI")) Finance.cpiAdjusted(t.balance, t.cpiBase, cpi.value ?: t.cpiBase) else t.balance
        val base = Finance.Track(t.name, bal, rate, t.monthsLeft, t.method == "EQUAL_PRINCIPAL")
        val from = runCatching { LocalDate.parse(t.balanceDate) }.getOrNull() ?: return base
        return Finance.rollForward(base, Finance.monthsSince(from, LocalDate.now(zone)))
    }

    /** The mortgage payment as a monthly bill (once). */
    fun addMortgageBill(familyId: String, userId: String, amount: Double, day: Int) = launchSafe {
        val title = ctx.getString(R.string.mg_bill_title)
        val existing = c.db.recurringPayments().observeForFamily(familyId).first().firstOrNull { it.title == title && it.deletedAt == null }
        val today = LocalDate.now(zone)
        val next = today.withDayOfMonth(day.coerceIn(1, today.lengthOfMonth())).let { if (it.isBefore(today)) it.plusMonths(1) else it }
        c.db.recurringPayments().upsert((existing ?: RecurringPaymentEntity(id = UUID.randomUUID().toString(), familyId = familyId, title = title, createdBy = userId))
            .copy(amount = Math.round(amount).toDouble(), dayOfMonth = day, nextDate = next.toString(), category = "housing.mortgage", kind = "BILL", updatedAt = now(), dirty = true))
        changed()
        _messages.tryEmit(UiMessage.Res(R.string.mg_bill_added))
    }

    // ---------------------------------------------------------------- incomes & maaser
    fun newIncome(familyId: String, userId: String) = IncomeSourceEntity(id = UUID.randomUUID().toString(), familyId = familyId, title = "", createdBy = userId)
    fun saveIncome(i: IncomeSourceEntity) = launchSafe { c.db.incomeSources().upsert(i.copy(updatedAt = now(), dirty = true)); changed() }
    fun deleteIncome(i: IncomeSourceEntity) = launchSafe {
        c.db.incomeSources().upsert(i.copy(deletedAt = now(), updatedAt = now(), dirty = true)); changed()
        Undo.offer(R.string.undo_deleted) { c.db.incomeSources().upsert(i.copy(deletedAt = null, updatedAt = now(), dirty = true)) }
    }
    private val prefs get() = ctx.getSharedPreferences("sf_finance", android.content.Context.MODE_PRIVATE)
    val maaserOn = MutableStateFlow(prefs.getBoolean("maaser", false))
    val maaserPercent = MutableStateFlow(prefs.getFloat("maaser_pct", 10f).toDouble())
    fun setMaaser(on: Boolean, pct: Double) { prefs.edit().putBoolean("maaser", on).putFloat("maaser_pct", pct.toFloat()).apply(); maaserOn.value = on; maaserPercent.value = pct }

    /** "The salary arrived" in one tap: an income entry of the expected amount, today. */
    fun salaryArrived(i: IncomeSourceEntity, userId: String, amount: Double, forMonth: java.time.YearMonth) = launchSafe {
        c.db.budgetEntrys().upsert(BudgetEntryEntity(id = UUID.randomUUID().toString(), familyId = i.familyId, kind = "INCOME", amount = amount, category = "salary",
            note = i.title, date = now(), payer = i.earner.ifBlank { userId }, createdBy = userId, forMonth = forMonth.toString(), dirty = true))
        changed()
    }

    // ---------------------------------------------------------------- subscriptions found in the budget
    fun addAsSubscription(familyId: String, userId: String, s: Finance.Subscription) = launchSafe {
        val today = LocalDate.now(zone)
        c.db.recurringPayments().upsert(RecurringPaymentEntity(id = UUID.randomUUID().toString(), familyId = familyId, kind = "SUBSCRIPTION", title = s.merchant,
            amount = Math.round(s.amount).toDouble(), dayOfMonth = today.dayOfMonth, nextDate = today.plusMonths(1).toString(), category = "subscriptions", createdBy = userId, dirty = true))
        changed()
        _messages.tryEmit(UiMessage.Res(R.string.an_sub_added, s.merchant))
    }

    // ---------------------------------------------------------------- rates (free public sources)
    val prime = MutableStateFlow<Double?>(prefs.getFloat("prime", -1f).takeIf { it >= 0 }?.toDouble())
    val cpi = MutableStateFlow<Double?>(prefs.getFloat("cpi", -1f).takeIf { it > 0 }?.toDouble())
    val ratesAt = MutableStateFlow(prefs.getLong("rates_at", 0L))
    val ratesError = MutableStateFlow("")

    /** Bank of Israel rate (+1.5 = prime) and the CPI (Central Bureau of Statistics). Kept for a day; can be typed by hand. */
    fun refreshRates(force: Boolean = false) = viewModelScope.launch {
        val wait = if (prefs.getString("rates_err", "").isNullOrBlank()) 12 * 3_600_000L else 30 * 60_000L
        if (!force && now() - ratesAt.value < wait) { ratesError.value = prefs.getString("rates_err", "").orEmpty(); return@launch }
        var err = ""
        withContext(Dispatchers.IO) {
            runCatching {
                val csv = get("https://edge.boi.gov.il/FusionEdgeServer/sdmx/v2/data/dataflow/BOI.STATISTICS/BR/1.0/MNT_RIB_BOI_D?format=csv&lastNObservations=1")
                val lines = csv.lines().filter { it.isNotBlank() }
                val head = lines.first().split(',').map { it.trim('"', ' ') }
                val row = lines.last().split(',').map { it.trim('"', ' ') }
                val v = row[head.indexOf("OBS_VALUE")].toDouble()
                prime.value = v + 1.5
            }.onFailure { err += "BOI " }
            runCatching {
                val js = get("https://api.cbs.gov.il/index/data/price?id=120010&format=json&download=false&last=1")
                val v = Regex("\"currBase\"\\s*:\\s*\\{[^}]*\"value\"\\s*:\\s*([0-9.]+)").find(js)?.groupValues?.get(1)?.toDouble()
                    ?: Regex("\"value\"\\s*:\\s*([0-9.]+)").find(js)!!.groupValues[1].toDouble()
                cpi.value = v
            }.onFailure { err += "CBS" }
        }
        ratesError.value = err.trim()
        ratesAt.value = now()
        prefs.edit().putFloat("prime", (prime.value ?: -1.0).toFloat()).putFloat("cpi", (cpi.value ?: -1.0).toFloat()).putLong("rates_at", ratesAt.value).putString("rates_err", ratesError.value).apply()
    }
    fun setPrime(v: Double) { prime.value = v; ratesError.value = ""; prefs.edit().putFloat("prime", v.toFloat()).putString("rates_err", "").apply() }
    fun setCpi(v: Double) { cpi.value = v; prefs.edit().putFloat("cpi", v.toFloat()).apply() }

    private fun get(url: String): String {
        val con = URL(url).openConnection() as HttpURLConnection
        con.connectTimeout = 10_000; con.readTimeout = 15_000
        con.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) SmartFamily")
        con.setRequestProperty("Accept", "text/csv, application/json, */*")
        return con.inputStream.bufferedReader().use { it.readText() }.also { con.disconnect() }
    }
}
