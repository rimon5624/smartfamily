package com.rimon.smartfamily.parcels

import android.content.Context
import com.rimon.smartfamily.smart.CardSpend
import com.rimon.smartfamily.smart.SentLog
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 3.1: messages that arrived while the phone kept the app asleep (battery saving) are read from the SMS inbox later,
 * so a parcel or a card charge is not lost. Needs the permission to read SMS; only what the user turned on is read.
 */
object SmsCatchUp {
    private val lock = Mutex()
    private fun prefs(c: Context) = c.getSharedPreferences("sf_sms", Context.MODE_PRIVATE)
    private fun key(text: String) = text.trim().hashCode().toString() + ":" + text.length

    /** When a message last reached the app by itself (0 = not since the update). */
    fun lastLive(c: Context) = prefs(c).getLong("live_at", 0L)
    fun missed(c: Context) = prefs(c).getInt("missed", 0)

    /** From the SMS receiver: this message was handled as it came. */
    suspend fun mark(c: Context, text: String) = lock.withLock {
        val log = SentLog.load(prefs(c), "msg"); log += key(text); log.save(keepDays = 10)
        prefs(c).edit().putLong("live_at", System.currentTimeMillis()).apply()
    }

    /** At most once in 2 hours. The first time only sets the starting point, so nothing old is added to the budget. */
    suspend fun run(c: Context, force: Boolean = false, now: Long = System.currentTimeMillis(), inbox: (Long) -> List<Triple<String, String, Long>> = { ParcelSmsScan.inbox(c, it) }): Int = lock.withLock {
        val cards = CardSpend.enabled(c); val parcels = ParcelInbox.smsOn(c)
        if (!cards && !parcels) return 0
        val p = prefs(c); val from = p.getLong("read_to", 0L)
        if (from == 0L) { p.edit().putLong("read_to", now).apply(); return 0 }
        // a message younger than 2 minutes may still be on its way through the receiver
        val to = now - 2 * 60_000L
        if (!force && to - from < 2 * 3_600_000L || to <= from) return 0
        val log = SentLog.load(p, "msg"); var n = 0
        inbox(maxOf(from, now - 7 * 86_400_000L)).filter { it.third <= to }.forEach { (sender, text, at) ->
            if (key(text) in log) return@forEach
            log += key(text)
            val card = cards && CardSpend.offer(c, text, sender, at)
            val r = if (!card && parcels) ParcelInbox.process(c, text, sender, "SMS", at) else ""
            if (card || r == "added" || r == "review") n++
        }
        log.save(keepDays = 10)
        p.edit().putLong("read_to", to).putInt("missed", p.getInt("missed", 0) + n).apply()
        n
    }
}
