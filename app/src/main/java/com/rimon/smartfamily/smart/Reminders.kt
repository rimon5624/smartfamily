package com.rimon.smartfamily.smart

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.rimon.smartfamily.MainActivity
import com.rimon.smartfamily.R
import com.rimon.smartfamily.SmartFamilyApp
import com.rimon.smartfamily.data.repo.EventOccurrence
import com.rimon.smartfamily.model.Role
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 2.8: one notification per reminder, shown once — dismissing it is final. Each opens its own item and has "Done" / "Paid"
 * and "Tomorrow". An alarm is set for the exact time of the next one; the 15-minute worker stays as a safety net
 * (it also sets the alarm again after the phone restarts). Nothing is shown between candle lighting and havdalah.
 */
object Reminders {
    private const val CHANNEL = "reminders"
    private const val GROUP = "sf_reminders"
    private val zone: ZoneId = ZoneId.of("Asia/Jerusalem")
    private val lock = Mutex()
    private fun prefs(c: Context) = c.getSharedPreferences("sf_reminders", Context.MODE_PRIVATE)

    /**
     * [key] = shown once; [slot] = its place in the notification shade (a newer reminder of the same item replaces the older);
     * [route] and [focus] = what a tap opens; [action] = DONE (chore) or PAID (bill), on [id].
     * [stamp] (2.9) = the state the reminder is about (the bill's date / when the chore was last done): a button on an old
     * notification does nothing once someone else has marked it.
     */
    data class Item(val key: String, val slot: String, val text: String, val route: String, val focus: String = "", val action: String = "", val id: String = "", val stamp: String = "")

    // ------------------------------------------------------------------ times
    /** From when until when a reminder of an event may be shown. An all-day event: 8:00 that day, or 20:00 the evening before. */
    fun window(start: Long, allDay: Boolean, remindMinutes: Int): Pair<Long, Long>? = when {
        remindMinutes <= 0 -> null
        allDay -> (if (remindMinutes >= 1440) start - 4 * 3_600_000L else start + 8 * 3_600_000L) to start + 18 * 3_600_000L
        else -> start - remindMinutes * 60_000L to start
    }
    private fun window(o: EventOccurrence) = window(o.start.time, o.event.allDay, o.event.remindMinutes)

    internal suspend fun collect(c: Context, now: Long): List<Item> {
        val k = (c.applicationContext as SmartFamilyApp).container
        val s = k.settings.current()
        val out = mutableListOf<Item>()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val hour = Instant.ofEpochMilli(now).atZone(zone).hour

        if (s.choreReminders) k.homeLife.choresDueBefore(now).forEach { ch ->
            if (ch.assignee.isNotEmpty() && ch.assignee != s.userId && !ch.assignee.startsWith("child-")) return@forEach
            out += Item("chore:${ch.id}:${ch.nextDue}", "chore:${ch.id}", ch.title, "chores", "chore:${ch.id}", "DONE", ch.id, "${ch.lastDoneAt ?: 0L}")
        }

        if (s.remindDates && hour >= 9) k.homeLife.allDatesForReminders().forEach { d ->
            val list = k.homeLife.nextOccurrences(d)
            val days = d.remindDays.split(',').mapNotNull { it.trim().toIntOrNull() }
            list.filter { it.daysAway in days }.forEach { occ ->
                val title = d.title + if (d.drive == "BOTH" && list.size > 1) " (" + c.getString(if (occ.hebrew) R.string.date_by_hebrew_short else R.string.date_by_greg_short) + ")" else ""
                val text = when (occ.daysAway) {
                    0 -> c.getString(R.string.rem_date_today, title)
                    1 -> c.getString(R.string.rem_date_tomorrow, title)
                    else -> c.getString(R.string.rem_date_in, title, occ.daysAway)
                }
                val on = today.plusDays(occ.daysAway.toLong())
                out += Item("date:${d.id}:$on:${occ.daysAway}", "date:${d.id}", text, "calendar", "day:$on")
            }
        }

        val events = k.homeLife.allEventsForReminders()
        if (s.remindEvents) k.homeLife.expand(events, now, now + 2 * 86_400_000L).forEach { o ->
            val (at, until) = window(o) ?: return@forEach
            if (now < at || now >= until) return@forEach
            val z = Instant.ofEpochMilli(o.start.time).atZone(zone)
            val whenText = if (o.event.allDay) (if (z.toLocalDate() == today) "" else " · " + c.getString(R.string.rem_1)) else " · %02d:%02d".format(z.hour, z.minute)
            out += Item("event:${o.event.id}:${o.start.time}", "event:${o.event.id}", o.event.title + whenText, "calendar", "day:${z.toLocalDate()}")
        }

        k.smartThings.tokenExpiresAt?.let { exp ->
            if (now in (exp - 3 * 3_600_000L) until exp) out += Item("st:$exp", "st", c.getString(R.string.rem_st_expiring), "smarthome")
        }

        if (s.remindHome && hour >= 20) {
            val tomorrow = today.plusDays(1).toString()
            k.kitchen.packedOn(tomorrow).filter { it.status == "PLANNED" && it.items.isNotBlank() }.forEach { p ->
                val who = k.kitchen.profile(p.profileId)?.personName.orEmpty()
                out += Item("packed:${p.id}:$tomorrow", "packed:${p.profileId}", c.getString(R.string.rem_packed, who, p.items.lines().joinToString(", ")), "kitchen/2")
            }
        }

        // once a month, family admins get a note if the server's own security check finds a problem
        runCatching {
            val sp = c.getSharedPreferences("sf_health", Context.MODE_PRIVATE)
            val admin = k.db.members().all().any { it.userId == s.userId && it.deletedAt == null && it.status == "ACTIVE" && Role.parse(it.role).canManage }
            if (admin && now - sp.getLong("sec_checked", 0L) > 30L * 86_400_000L) {
                val issues = com.rimon.smartfamily.ui.screens.Health.securityIssues(c)
                if (issues != null) {
                    sp.edit().putLong("sec_checked", now).apply()
                    if (issues.isNotEmpty()) out += Item("sec:${now / 86_400_000L}", "sec", c.getString(R.string.hl_security_alert, issues.size), "health")
                }
            }
        }

        if (hour >= 9) runCatching {
            k.db.families().all().filter { it.deletedAt == null }.forEach { fam ->
                val auto = k.db.mortgageTracks().observeForFamily(fam.id).first().isNotEmpty()   // 2.9: written by itself, no "Paid"
                k.db.recurringPayments().observeForFamily(fam.id).first().filter { it.active }.forEach { p ->
                    var next = runCatching { LocalDate.parse(p.nextDate) }.getOrNull() ?: return@forEach
                    if (next.isBefore(today.minusDays(Bills.GRACE_DAYS))) {
                        while (next.isBefore(today)) next = Bills.step(next, p.period)
                        k.db.recurringPayments().upsert(p.copy(nextDate = next.toString(), updatedAt = now, dirty = true))
                    } else if (s.remindMoney && !next.isAfter(today.plusDays(1)))
                        out += Item("bill:${p.id}:${p.nextDate}", "bill:${p.id}", c.getString(R.string.rem_bill, p.title, String.format("%.0f", p.amount)), "money/0", "bill:${p.id}", if (Mortgage.isBill(p, c.getString(R.string.mg_bill_title)) && auto) "" else "PAID", p.id, p.nextDate)
                }
                if (s.remindHome) {
                    k.extras.expiring(30).filter { it.familyId == fam.id }.forEach { e ->
                        out += Item("warranty:${e.id}:${e.expiresAt}", "warranty:${e.id}", c.getString(R.string.rem_warranty, e.title), "homebook/0")
                    }
                    k.db.kitItems().observeForFamily(fam.id).first().filter { it.expiresAt.isNotBlank() }.forEach { i ->
                        val d = runCatching { LocalDate.parse(i.expiresAt) }.getOrNull() ?: return@forEach
                        if (!d.isAfter(today.plusDays(14))) out += Item("kit:${i.id}:${i.expiresAt}", "kit:${i.id}", c.getString(R.string.rem_kit, i.title), "homex/2")
                    }
                }
            }
        }

        // a weekly summary on Saturday night after havdalah
        if (s.remindHome && today.dayOfWeek == java.time.DayOfWeek.SATURDAY && hour >= 20) runCatching {
            val weekAgo = now - 7 * 86_400_000L
            val fam = k.db.families().all().firstOrNull { it.id == s.activeFamilyId } ?: k.db.families().all().firstOrNull()
            if (fam != null) {
                val done = k.db.choreCompletions().observeForFamily(fam.id).first().count { it.doneAt >= weekAgo && it.approved }
                val spent = k.db.budgetEntrys().observeForFamily(fam.id).first().filter { it.kind == "EXPENSE" && it.date >= weekAgo && !it.monthly }.sumOf { it.amount }
                val nextWeek = k.homeLife.expand(events.filter { it.familyId == fam.id }, now, now + 7 * 86_400_000L).size
                out += Item("weekly:$today", "weekly", c.getString(R.string.rem_weekly, done, String.format("%.0f", spent), nextWeek), "finance/analysis")
            }
        }
        return out
    }

    private suspend fun holy(c: Context): Boolean {
        val s = (c.applicationContext as SmartFamilyApp).container.settings.current()
        return runCatching { Zmanim.isHolyTime(Cities.byKey(s.zmanimCity)) }.getOrDefault(false)
    }

    /** Shows what is due and not shown yet; returns the keys shown (for the tests). */
    suspend fun check(c: Context): List<String> = lock.withLock {
        runCatching { Mortgage.record(c) }
        val fresh = if (holy(c)) emptyList() else {
            val now = System.currentTimeMillis()
            // before 2.8 a date's key held the time of the check ("date:id:1766390000000:7")
            val log = SentLog.load(prefs(c), "keys") { old ->
                val x = old.split(':')
                if (x.size == 4 && x[0] == "date" && x[2].length > 10) "date:${x[1]}:${Instant.ofEpochMilli(x[2].toLongOrNull() ?: 0L).atZone(zone).toLocalDate()}:${x[3]}" else old
            }
            val snoozed = takeSnoozed(c, now).filter { stillOpen(c, it) }
            val list = (snoozed + collect(c, now)).distinctBy { it.key }.filter { it.key !in log }
            if (list.isNotEmpty()) show(c, list)
            list.forEach { log += it.key }
            log.save()
            list
        }
        setAlarm(c)
        fresh.map { it.key }
    }

    // ------------------------------------------------------------------ the next alarm
    /** Call after any local change: the next reminder may have moved. */
    fun reschedule(c: Context) { CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { runCatching { setAlarm(c.applicationContext) } } }

    suspend fun nextTime(c: Context, now: Long = System.currentTimeMillis()): Long {
        val k = (c.applicationContext as SmartFamilyApp).container
        val s = k.settings.current()
        val end = now + 3 * 86_400_000L
        val times = mutableListOf<Long>()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        for (d in 0L..1L) listOf(9, 20).forEach { h -> times += today.plusDays(d).atTime(h, 0).atZone(zone).toInstant().toEpochMilli() }
        if (s.choreReminders) k.homeLife.choresDueBefore(end).forEach { times += it.nextDue }
        if (s.remindEvents) k.homeLife.expand(k.homeLife.allEventsForReminders(), now, end).forEach { o -> window(o)?.let { times += it.first } }
        snoozed(c).forEach { times += it.first }
        return times.filter { it > now }.min()
    }

    private suspend fun setAlarm(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(c, 8900, Intent(c, ReminderReceiver::class.java).setAction(ReminderReceiver.ALARM), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val at = nextTime(c)
        runCatching {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    /** Whether what a "Done" / "Paid" reminder asks for is still to be done. */
    suspend fun stillOpen(c: Context, i: Item): Boolean {
        val k = (c.applicationContext as SmartFamilyApp).container
        return when {
            i.id.isBlank() -> true
            i.slot.startsWith("chore:") -> k.db.chores().get(i.id)?.let { ch -> ch.deletedAt == null && ch.active && (if (i.stamp.isBlank()) ch.nextDue <= System.currentTimeMillis() else "${ch.lastDoneAt ?: 0L}" == i.stamp) } == true
            i.slot.startsWith("bill:") -> k.db.recurringPayments().get(i.id)?.let { p -> p.deletedAt == null && p.active &&
                (if (i.stamp.isBlank()) runCatching { !LocalDate.parse(p.nextDate).isAfter(LocalDate.now(zone).plusDays(1)) }.getOrDefault(false) else p.nextDate == i.stamp) } == true
            else -> true
        }
    }

    // ------------------------------------------------------------------ "tomorrow"
    private fun snoozed(c: Context): List<Pair<Long, Item>> = runCatching {
        val a = JSONArray(prefs(c).getString("snoozed", "[]"))
        (0 until a.length()).map { i -> a.getJSONObject(i).let { o ->
            o.getLong("at") to Item(o.getString("key"), o.getString("slot"), o.getString("text"), o.getString("route"), o.optString("focus"), o.optString("action"), o.optString("id"), o.optString("stamp")) } }
    }.getOrDefault(emptyList())
    private fun saveSnoozed(c: Context, l: List<Pair<Long, Item>>) {
        val a = JSONArray()
        l.forEach { (at, i) -> a.put(JSONObject().put("at", at).put("key", i.key).put("slot", i.slot).put("text", i.text).put("route", i.route).put("focus", i.focus).put("action", i.action).put("id", i.id).put("stamp", i.stamp)) }
        prefs(c).edit().putString("snoozed", a.toString()).apply()
    }
    private fun takeSnoozed(c: Context, now: Long): List<Item> {
        val all = snoozed(c)
        val due = all.filter { it.first <= now }
        if (due.isNotEmpty()) saveSnoozed(c, all - due.toSet())
        return due.map { it.second }
    }
    /** "Tomorrow": the same reminder at 9:00 tomorrow. */
    suspend fun snooze(c: Context, i: Item) = lock.withLock {
        val at = Instant.now().atZone(zone).toLocalDate().plusDays(1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        saveSnoozed(c, snoozed(c).filter { it.second.slot != i.slot } + (at to i.copy(key = "snz:$at:${i.slot}")))
        setAlarm(c)
    }

    // ------------------------------------------------------------------ notifications
    fun notificationId(slot: String) = 100_000 + Math.floorMod(slot.hashCode(), 900_000)

    private fun show(c: Context, items: List<Item>) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, c.getString(R.string.notif_channel_reminders), NotificationManager.IMPORTANCE_DEFAULT))
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val many = items.size > 1
        items.forEach { i ->
            val nid = notificationId(i.slot)
            val open = PendingIntent.getActivity(c, nid, Intent(c, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, i.route).putExtra(MainActivity.EXTRA_FOCUS, i.focus)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), flags)
            fun act(name: String) = PendingIntent.getBroadcast(c, nid, ReminderReceiver.intent(c, name, i), flags)
            val b = NotificationCompat.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_notification).setContentTitle(i.text)
                .setContentIntent(open).setAutoCancel(true).setGroup(GROUP)
                .setGroupAlertBehavior(if (many) NotificationCompat.GROUP_ALERT_SUMMARY else NotificationCompat.GROUP_ALERT_ALL)
            if (i.text.length > 35) b.setContentText(i.text).setStyle(NotificationCompat.BigTextStyle().bigText(i.text))
            if (i.action == "DONE") b.addAction(0, c.getString(R.string.rem_act_done), act(ReminderReceiver.DONE))
            if (i.action == "PAID") b.addAction(0, c.getString(R.string.rem_act_paid), act(ReminderReceiver.PAID))
            if (i.slot != "weekly" && i.slot != "st") b.addAction(0, c.getString(R.string.rem_act_tomorrow), act(ReminderReceiver.SNOOZE))
            runCatching { NotificationManagerCompat.from(c).notify(nid, b.build()) }
        }
        if (many) {
            val open = PendingIntent.getActivity(c, 8901, Intent(c, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "today"), flags)
            val sum = NotificationCompat.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_notification).setContentTitle(c.getString(R.string.rem_title, items.size))
                .setContentText(items.joinToString(" · ") { it.text }).setStyle(NotificationCompat.InboxStyle().also { st -> items.take(7).forEach { st.addLine(it.text) } })
                .setContentIntent(open).setAutoCancel(true).setGroup(GROUP).setGroupSummary(true).setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY).build()
            runCatching { NotificationManagerCompat.from(c).notify(8901, sum) }
        }
    }
    fun cancel(c: Context, slot: String) { runCatching { NotificationManagerCompat.from(c).cancel(notificationId(slot)) } }
}

/** The alarm of the next reminder, and the buttons on a reminder. */
class ReminderReceiver : BroadcastReceiver() {
    companion object {
        const val ALARM = "com.rimon.smartfamily.reminder.ALARM"
        const val DONE = "com.rimon.smartfamily.reminder.DONE"
        const val PAID = "com.rimon.smartfamily.reminder.PAID"
        const val SNOOZE = "com.rimon.smartfamily.reminder.SNOOZE"
        fun intent(c: Context, action: String, i: Reminders.Item): Intent = Intent(c, ReminderReceiver::class.java).setAction(action)
            .putExtra("key", i.key).putExtra("slot", i.slot).putExtra("text", i.text).putExtra("route", i.route).putExtra("focus", i.focus).putExtra("act", i.action).putExtra("id", i.id).putExtra("stamp", i.stamp)
    }

    override fun onReceive(context: Context, intent: Intent) {
        val c = context.applicationContext
        val done = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { try { runCatching { handle(c, intent) } } finally { done.finish() } }
    }

    private suspend fun handle(c: Context, intent: Intent) {
        fun x(n: String) = intent.getStringExtra(n).orEmpty()
        val k = (c as SmartFamilyApp).container
        val slot = x("slot"); val id = x("id")
        if (slot.isNotBlank()) Reminders.cancel(c, slot)
        val item = Reminders.Item(x("key"), slot, x("text"), x("route"), x("focus"), x("act"), id, x("stamp"))
        if ((intent.action == DONE || intent.action == PAID) && !Reminders.stillOpen(c, item)) {
            android.os.Handler(android.os.Looper.getMainLooper()).post { android.widget.Toast.makeText(c, R.string.rem_already, android.widget.Toast.LENGTH_LONG).show() }
            return
        }
        when (intent.action) {
            ALARM -> Reminders.check(c)
            SNOOZE -> Reminders.snooze(c, item)
            DONE -> {
                val s = k.settings.current()
                val ch = k.db.chores().get(id) ?: return
                val child = k.db.members().all().firstOrNull { it.familyId == ch.familyId && it.userId == s.userId }?.let { Role.parse(it.role) == Role.CHILD } == true
                k.homeLife.complete(id, s.userId, child, Cities.byKey(s.zmanimCity), seen = x("stamp").toLongOrNull())
            }
            PAID -> k.db.recurringPayments().get(id)?.let { p -> Bills.pay(c, p, p.amount, record = Bills.already(c, p, p.amount) == null) }
        }
        runCatching { com.rimon.smartfamily.widget.Widgets.refresh(c) }
    }
}
