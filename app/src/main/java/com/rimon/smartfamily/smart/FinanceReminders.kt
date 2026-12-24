package com.rimon.smartfamily.smart

import android.content.Context
import com.rimon.smartfamily.AppContainer
import com.rimon.smartfamily.R
import com.rimon.smartfamily.model.Role
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.flow.first

/**
 * 2.6 money reminders (adults of the family, from the 15-minute reminder worker; never during Shabbat / holidays):
 *  - a category passed 80% / 100% of its monthly limit;
 *  - an expected salary has not arrived 2 days after its pay day.
 */
object FinanceReminders {
    private val zone: ZoneId = ZoneId.systemDefault()

    suspend fun check(c: Context, k: AppContainer) {
        val s = k.settings.current()
        val me = s.userId
        if (!s.remindMoney) return
        val p = c.getSharedPreferences("sf_finance_rem", Context.MODE_PRIVATE)
        val sent = SentLog.load(p, "sent")
        val today = LocalDate.now(zone)
        val ym = YearMonth.from(today)
        val fams = k.db.members().all().filter { it.userId == me && it.deletedAt == null && it.status == "ACTIVE" && Role.parse(it.role) != Role.CHILD }.map { it.familyId }.distinct()
        for (fam in fams) {
            val entries = k.db.budgetEntrys().allForFamily(fam).filter { it.deletedAt == null }
                .map { Finance.Entry(it.amount, it.category, it.note, Instant.ofEpochMilli(it.date).atZone(zone).toLocalDate(), it.kind == "INCOME", it.monthly, it.forMonth, it.payer, it.untilMonth) }
            // limits (per category, and 2.7 "total" for all expenses)
            val byCat = Finance.byCategory(entries, ym)
            val allSpent = Finance.total(entries, ym, false)
            k.db.budgetLimits().allForFamily(fam).filter { it.deletedAt == null && it.monthly > 0 }.forEach { l ->
                val spent = if (l.category == "total") allSpent else byCat[l.category] ?: 0.0
                val pct = (spent / l.monthly * 100).toInt()
                val level = when { pct >= 100 -> 100; pct >= 80 -> 80; else -> 0 }
                val key = "lim:$fam:${l.category}:$ym:$level"
                if (level > 0 && key !in sent) {
                    sent += key
                    val name = c.getString(catName(l.category))
                    notify(c, c.getString(if (level >= 100) R.string.fr_limit_over_title else R.string.fr_limit_near_title, name),
                        c.getString(R.string.fr_limit_body, "₪%,.0f".format(spent), "₪%,.0f".format(l.monthly), pct), 7400 + Math.floorMod(key.hashCode(), 40))
                }
            }
            // 3.1: after Shabbat (until Sunday noon) — the week in one notification
            val sat = when (today.dayOfWeek) { java.time.DayOfWeek.SATURDAY -> today; java.time.DayOfWeek.SUNDAY -> if (java.time.LocalTime.now(zone).hour < 14) today.minusDays(1) else null; else -> null }
            val weekKey = "week:$fam:$sat"
            if (sat != null && weekKey !in sent) WeekSummary.of(entries, sat)?.let { w ->
                sent += weekKey
                notify(c, c.getString(R.string.wk_title, nis(w.spent)), weekText(c, k, fam, entries, w, today), 7470 + Math.floorMod(fam.hashCode(), 5))
            }
            // 3.1: a subscription that went up, the same charge twice, an unusually high bill
            Anomalies.find(entries, today).forEach { a ->
                val key = "odd:$fam:${a.key}"
                if (key !in sent) { sent += key; notify(c, oddTitle(c, a), oddText(c, a), 7500 + Math.floorMod(a.key.hashCode(), 40)) }
            }
            // salaries
            k.db.incomeSources().allActive().filter { it.familyId == fam }.forEach { i ->
                if (today.dayOfMonth < (i.payDay + 2).coerceAtMost(ym.lengthOfMonth())) return@forEach
                val due = Finance.expectedSalaryMonth(today, i.payDay)
                val got = entries.any { Finance.matchesSource(it, i.title, i.earner) && (Finance.salaryMonth(it) == due || it.monthly && Finance.inMonth(it, ym)) }
                val key = "sal:${i.id}:$due"
                if (!got && key !in sent) {
                    sent += key
                    val name = due.month.getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, c.resources.configuration.locales[0]) + " " + due.year
                    notify(c, c.getString(R.string.fr_salary_title), c.getString(R.string.fr_salary_body2, i.title, name, i.payDay), 7450 + Math.floorMod(i.id.hashCode(), 20))
                }
            }
        }
        sent.save()
    }

    private fun nis(v: Double) = "₪%,.0f".format(v)
    suspend fun weekText(c: Context, k: AppContainer, fam: String, entries: List<Finance.Entry>, w: WeekSummary.Result, today: LocalDate): String {
        val lines = mutableListOf<String>()
        if (w.average > 0) lines += c.getString(if (w.spent > w.average) R.string.wk_above else R.string.wk_below, nis(abs(w.spent - w.average)), nis(w.average))
        if (w.top.isNotEmpty()) lines += c.getString(R.string.wk_top, w.top.joinToString(" · ") { c.getString(catName(it.first)) + " " + nis(it.second) })
        w.unusual?.let { (cat, v, u) -> lines += "⚠️ " + c.getString(R.string.wk_unusual, c.getString(catName(cat)), nis(v), nis(u)) }
        if (w.fixed > 0) lines += c.getString(R.string.wk_fixed, nis(w.fixed))
        val toCome = ToCome.of(k.db.budgetEntrys().allForFamily(fam), k.db.recurringPayments().observeForFamily(fam).first(), k.db.mortgageTracks().observeForFamily(fam).first(),
            k.db.plannedExpenses().observeForFamily(fam).first(), today, Rates.prime(c), Rates.cpi(c), c.getString(R.string.mg_bill_title))
        val cap = k.db.budgetLimits().allForFamily(fam).firstOrNull { it.category == "total" && it.deletedAt == null }?.monthly ?: 0.0
        SafeToSpend.of(entries, k.db.incomeSources().allActive().filter { it.familyId == fam }, cap, ToCome.sum(toCome), today)?.let { r ->
            lines += if (r.left < 0) c.getString(R.string.wk_over, nis(abs(r.left))) else c.getString(R.string.wk_left, nis(r.left), nis(r.today)) }
        return lines.joinToString("\n")
    }
    fun oddTitle(c: Context, a: Anomalies.Item) = c.getString(when (a.kind) { Anomalies.Kind.PRICE_UP -> R.string.od_up; Anomalies.Kind.DOUBLE -> R.string.od_double; Anomalies.Kind.HIGH -> R.string.od_high }, a.title)
    fun oddText(c: Context, a: Anomalies.Item): String { val f = { v: Double -> CardSpend.money(v) }
        return if (a.kind == Anomalies.Kind.DOUBLE) c.getString(R.string.od_double_body, f(a.amount), "${a.date.dayOfMonth}/${a.date.monthValue}") else c.getString(if (a.kind == Anomalies.Kind.PRICE_UP) R.string.od_up_body else R.string.od_high_body, f(a.amount), f(Math.round(a.before * 100) / 100.0)) }

    private fun catName(k: String) = when (k) {
        "total" -> R.string.budget_total
        "food" -> R.string.bcat_food; "home" -> R.string.bcat_home; "housing" -> R.string.bcat_housing; "bills" -> R.string.bcat_bills; "phone" -> R.string.bcat_phone
        "insurance" -> R.string.bcat_insurance; "kids" -> R.string.bcat_kids; "education" -> R.string.bcat_education; "car" -> R.string.bcat_car; "transit" -> R.string.bcat_transit
        "health" -> R.string.bcat_health; "beauty" -> R.string.bcat_beauty; "clothes" -> R.string.bcat_clothes; "fun" -> R.string.bcat_fun; "vacation" -> R.string.bcat_vacation
        "subscriptions" -> R.string.bcat_subscriptions; "pets" -> R.string.bcat_pets; "gifts" -> R.string.bcat_gifts; "donations" -> R.string.bcat_donations; "savings" -> R.string.bcat_savings
        else -> R.string.bcat_other
    }

    private fun notify(c: Context, title: String, text: String, id: Int) = show(c, "money", c.getString(R.string.mod_budget), title, text, "finance/analysis", id)
    fun show(c: Context, channel: String, channelName: String, title: String, text: String, route: String, id: Int) {
        if (android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(c, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val nm = c.getSystemService(android.app.NotificationManager::class.java)
        nm.createNotificationChannel(android.app.NotificationChannel(channel, channelName, android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val open = android.app.PendingIntent.getActivity(c, 7399 + route.hashCode(),
            android.content.Intent(c, com.rimon.smartfamily.MainActivity::class.java).putExtra(com.rimon.smartfamily.MainActivity.EXTRA_ROUTE, route)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        val n = androidx.core.app.NotificationCompat.Builder(c, channel).setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(text)
            .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true).build()
        runCatching { androidx.core.app.NotificationManagerCompat.from(c).notify(id, n) }
    }
}
