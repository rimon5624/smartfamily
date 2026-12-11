package com.rimon.smartfamily.smart

import android.content.Context
import com.rimon.smartfamily.AppContainer
import com.rimon.smartfamily.R
import com.rimon.smartfamily.model.Role
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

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
        val p = c.getSharedPreferences("sf_finance_rem", Context.MODE_PRIVATE)
        val sent = p.getStringSet("sent", emptySet()).orEmpty().toMutableSet()
        val today = LocalDate.now(zone)
        val ym = YearMonth.from(today)
        val fams = k.db.members().all().filter { it.userId == me && it.deletedAt == null && it.status == "ACTIVE" && Role.parse(it.role) != Role.CHILD }.map { it.familyId }.distinct()
        for (fam in fams) {
            val entries = k.db.budgetEntrys().allForFamily(fam).filter { it.deletedAt == null }
                .map { Finance.Entry(it.amount, it.category, it.note, Instant.ofEpochMilli(it.date).atZone(zone).toLocalDate(), it.kind == "INCOME", it.monthly, it.forMonth, it.payer) }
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
            // salaries
            k.db.incomeSources().allActive().filter { it.familyId == fam }.forEach { i ->
                if (today.dayOfMonth < (i.payDay + 2).coerceAtMost(ym.lengthOfMonth())) return@forEach
                val due = Finance.expectedSalaryMonth(today, i.payDay)
                val got = entries.any { Finance.matchesSource(it, i.title, i.earner) && Finance.salaryMonth(it) == due }
                val key = "sal:${i.id}:$due"
                if (!got && key !in sent) {
                    sent += key
                    val name = due.month.getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, c.resources.configuration.locales[0]) + " " + due.year
                    notify(c, c.getString(R.string.fr_salary_title), c.getString(R.string.fr_salary_body2, i.title, name, i.payDay), 7450 + Math.floorMod(i.id.hashCode(), 20))
                }
            }
        }
        p.edit().putStringSet("sent", sent.toList().takeLast(300).toSet()).apply()
    }

    private fun catName(k: String) = when (k) {
        "total" -> R.string.budget_total
        "food" -> R.string.bcat_food; "home" -> R.string.bcat_home; "housing" -> R.string.bcat_housing; "bills" -> R.string.bcat_bills; "phone" -> R.string.bcat_phone
        "insurance" -> R.string.bcat_insurance; "kids" -> R.string.bcat_kids; "education" -> R.string.bcat_education; "car" -> R.string.bcat_car; "transit" -> R.string.bcat_transit
        "health" -> R.string.bcat_health; "beauty" -> R.string.bcat_beauty; "clothes" -> R.string.bcat_clothes; "fun" -> R.string.bcat_fun; "vacation" -> R.string.bcat_vacation
        "subscriptions" -> R.string.bcat_subscriptions; "pets" -> R.string.bcat_pets; "gifts" -> R.string.bcat_gifts; "donations" -> R.string.bcat_donations; "savings" -> R.string.bcat_savings
        else -> R.string.bcat_other
    }

    private fun notify(c: Context, title: String, text: String, id: Int) {
        if (android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(c, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val nm = c.getSystemService(android.app.NotificationManager::class.java)
        nm.createNotificationChannel(android.app.NotificationChannel("money", c.getString(R.string.mod_budget), android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val open = android.app.PendingIntent.getActivity(c, 7399,
            android.content.Intent(c, com.rimon.smartfamily.MainActivity::class.java).putExtra(com.rimon.smartfamily.MainActivity.EXTRA_ROUTE, "finance/analysis")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        val n = androidx.core.app.NotificationCompat.Builder(c, "money").setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(text)
            .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true).build()
        runCatching { androidx.core.app.NotificationManagerCompat.from(c).notify(id, n) }
    }
}
