package com.rimon.smartfamily.parcels

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.rimon.smartfamily.R
import com.rimon.smartfamily.SmartFamilyApp
import com.rimon.smartfamily.smart.Cities
import com.rimon.smartfamily.smart.Zmanim
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 2.4 parcel reminders — personal to this phone (nothing is shared):
 *  - daily: at a chosen time on chosen days, only when parcels are waiting (off by default);
 *  - per parcel: "remind me" at a date & time;
 *  - before the last pick-up day: at 10:00 the day before (on by default).
 * An alarm wakes the app at the next reminder; the 15-minute reminder worker is the safety net (and after a reboot).
 * Nothing is shown during Shabbat / holidays; held reminders come after.
 */
object ParcelReminders {
    private val zone: ZoneId = ZoneId.of("Asia/Jerusalem")
    private val lock = Mutex()
    private fun prefs(c: Context) = c.getSharedPreferences("sf_parcel_rem", Context.MODE_PRIVATE)

    // ---- settings ----
    fun dailyOn(c: Context) = prefs(c).getBoolean("daily", false)
    fun dailyMinute(c: Context) = prefs(c).getInt("daily_min", 18 * 60)
    /** java.time day-of-week numbers (1 = Monday … 7 = Sunday). Default: every day but Saturday. */
    fun dailyDays(c: Context): Set<Int> = prefs(c).getStringSet("daily_days", null)?.mapNotNull { it.toIntOrNull() }?.toSet() ?: setOf(1, 2, 3, 4, 5, 7)
    fun setDaily(c: Context, on: Boolean, minute: Int, days: Set<Int>) {
        prefs(c).edit().putBoolean("daily", on).putInt("daily_min", minute.coerceIn(0, 24 * 60 - 1)).putStringSet("daily_days", days.map { it.toString() }.toSet()).apply()
        schedule(c)
    }
    fun deadlineOn(c: Context) = prefs(c).getBoolean("deadline", true)
    fun setDeadlineOn(c: Context, on: Boolean) { prefs(c).edit().putBoolean("deadline", on).apply(); schedule(c) }

    /** parcel id → when to remind (epoch ms). */
    fun perParcel(c: Context): Map<String, Long> = prefs(c).getStringSet("per", emptySet()).orEmpty()
        .mapNotNull { s -> s.split('|').takeIf { it.size == 2 }?.let { (id, at) -> at.toLongOrNull()?.let { id to it } } }.toMap()
    private fun putPerParcel(c: Context, m: Map<String, Long>) = prefs(c).edit().putStringSet("per", m.map { "${it.key}|${it.value}" }.toSet()).apply()
    fun remindAt(c: Context, parcelId: String): Long? = perParcel(c)[parcelId]
    fun setRemind(c: Context, parcelId: String, at: Long?) {
        putPerParcel(c, perParcel(c).toMutableMap().also { if (at == null) it.remove(parcelId) else it[parcelId] = at })
        schedule(c)
    }

    // ---- times ----
    fun nextDaily(now: Long, minute: Int, days: Set<Int>): Long? {
        if (days.isEmpty()) return null
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        for (i in 0..7) {
            val d = today.plusDays(i.toLong())
            if (d.dayOfWeek.value !in days) continue
            val t = d.atStartOfDay(zone).plusMinutes(minute.toLong()).toInstant().toEpochMilli()
            if (t > now) return t
        }
        return null
    }
    /** 10:00 on the day before the last pick-up day. */
    fun deadlineReminder(deadlineAt: Long): Long =
        Instant.ofEpochMilli(deadlineAt).atZone(zone).toLocalDate().minusDays(1).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()

    private fun dayKey(t: Long): String = Instant.ofEpochMilli(t).atZone(zone).toLocalDate().toString()

    // ---- firing ----
    /** Shows whatever is due; safe to call often. */
    suspend fun check(c: Context) = lock.withLock {
        val app = c.applicationContext as SmartFamilyApp
        val k = app.container
        val s = k.settings.current()
        if (runCatching { Zmanim.isHolyTime(Cities.byKey(s.zmanimCity)) }.getOrDefault(false)) { schedule(c); return@withLock }
        val p = prefs(c)
        val sent = p.getStringSet("sent", emptySet()).orEmpty().toMutableSet()
        val now = System.currentTimeMillis()
        val waiting = k.db.parcels().waiting().map { it to ParcelInbox.details(c, it) }

        // daily summary (today's time has passed, not yet shown today, not more than 6 hours late)
        if (dailyOn(c)) {
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            val at = today.atStartOfDay(zone).plusMinutes(dailyMinute(c).toLong()).toInstant().toEpochMilli()
            val key = "daily:${today}"
            if (today.dayOfWeek.value in dailyDays(c) && now >= at && now - at < 6 * 3_600_000L && key !in sent) {
                sent += key
                if (waiting.isNotEmpty()) {
                    val lines = waiting.take(4).joinToString("\n") { (e, d) -> "• " + (d?.let { ParcelInbox.describe(c, it) } ?: e.storeName.ifBlank { c.getString(R.string.pc_title) }) }
                    ParcelInbox.notifyParcel(c, if (waiting.size == 1) c.getString(R.string.pc_rem_daily_one) else c.getString(R.string.pc_rem_daily_many, waiting.size), lines, id = 801)
                }
            }
        }

        // per parcel
        val per = perParcel(c).toMutableMap()
        per.filter { it.value <= now }.forEach { (id, _) ->
            per.remove(id)
            val hit = waiting.firstOrNull { it.first.id == id } ?: return@forEach
            ParcelInbox.notifyParcel(c, c.getString(R.string.pc_rem_title), hit.second?.let { ParcelInbox.describe(c, it) } ?: hit.first.storeName, id = id.hashCode())
        }
        putPerParcel(c, per)

        // the day before the last pick-up day
        if (deadlineOn(c)) waiting.forEach { (e, d) ->
            val dl = d?.deadlineAt ?: return@forEach
            val key = "dl:${e.id}:$dl"
            if (now >= deadlineReminder(dl) && now < dl && key !in sent) {
                sent += key
                val last = dayKey(dl) == dayKey(now)
                ParcelInbox.notifyParcel(c, c.getString(if (last) R.string.pc_rem_dl_today else R.string.pc_rem_dl_tomorrow), ParcelInbox.describe(c, d), id = (e.id + "dl").hashCode())
            }
        }
        p.edit().putStringSet("sent", sent.toList().takeLast(300).toSet()).apply()
        schedule(c)
    }

    /** Sets one alarm at the next reminder (inexact, no special permission; may be a few minutes late in deep sleep). */
    fun schedule(c: Context) {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val next = runCatching { nextDue(c) }.getOrNull()
            val am = c.getSystemService(AlarmManager::class.java) ?: return@launch
            val pi = PendingIntent.getBroadcast(c, 8800, Intent(c, ParcelReminderReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            am.cancel(pi)
            if (next != null) runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi) }
        }
    }

    private suspend fun nextDue(c: Context): Long? {
        val now = System.currentTimeMillis()
        val times = mutableListOf<Long>()
        if (dailyOn(c)) nextDaily(now, dailyMinute(c), dailyDays(c))?.let { times += it }
        times += perParcel(c).values.filter { it > now }
        if (deadlineOn(c)) {
            val k = (c.applicationContext as SmartFamilyApp).container
            k.db.parcels().waiting().forEach { e -> ParcelInbox.details(c, e)?.deadlineAt?.let { dl -> deadlineReminder(dl).takeIf { it > now && it < dl }?.let { times += it } } }
        }
        return times.minOrNull()
    }

    /** Quick choices for "remind me": tonight 20:00, tomorrow 09:00, in 2 hours. */
    fun quick(now: Long = System.currentTimeMillis()): List<Pair<String, Long>> {
        val today: LocalDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val tonight = today.atTime(20, 0).atZone(zone).toInstant().toEpochMilli()
        return listOfNotNull(
            ("2h" to now + 2 * 3_600_000L),
            tonight.takeIf { it - now > 30 * 60_000L }?.let { "tonight" to it },
            ("tomorrow" to today.plusDays(1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()),
        )
    }
}

class ParcelReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val done = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try { ParcelReminders.check(context.applicationContext) } finally { done.finish() }
        }
    }
}
