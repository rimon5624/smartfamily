package com.rimon.smartfamily.smart

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.rimon.smartfamily.SmartFamilyApp
import java.util.concurrent.TimeUnit

/**
 * Every 15 minutes: widgets, subscribed calendars, money reminders and a safety net for the exact alarms of [Reminders].
 * TOG-4: nothing is shown between candle lighting and havdalah; held reminders appear after.
 */
class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val c = (applicationContext as SmartFamilyApp).container
        val s = c.settings.current()
        runCatching { com.rimon.smartfamily.widget.Widgets.refresh(applicationContext) }
        runCatching { IcsSubscriptions.refreshDue(c) } // 2.2 subscribed calendars
        runCatching { com.rimon.smartfamily.parcels.ParcelReminders.check(applicationContext) } // 2.4 parcel reminders (own settings)
        // 2.9: a mortgage that depends on prime or the CPI keeps them up to date
        runCatching { if (c.db.mortgageTracks().all().any { it.deletedAt == null && (it.kind == "PRIME" || it.kind.endsWith("_CPI")) }) Rates.refresh(applicationContext) }
        runCatching { Mortgage.record(applicationContext) }
        runCatching { com.rimon.smartfamily.parcels.SmsCatchUp.run(applicationContext) } // 3.1: messages the phone did not deliver in time
        // 2.6 money reminders: card billing days, category limits, salaries — not during Shabbat / holidays
        if (!runCatching { Zmanim.isHolyTime(Cities.byKey(s.zmanimCity)) }.getOrDefault(false)) {
            runCatching { CardSpend.check(applicationContext) }
            runCatching { FinanceReminders.check(applicationContext, c) }
        }
        // 2.8: every reminder with its own notification, shown once (see Reminders)
        runCatching { Reminders.check(applicationContext) }
        return Result.success()
    }

    companion object {
        private const val WORK = "sf_reminders"

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<ReminderWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
