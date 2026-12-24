package com.rimon.smartfamily.parcels

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.rimon.smartfamily.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** 2.3: incoming SMS → parcel pipeline (only when the user turned SMS reading on in the parcels setup). */
class ParcelSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val cards = com.rimon.smartfamily.smart.CardSpend.enabled(context)
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION || !(ParcelInbox.smsOn(context) || cards)) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val sender = parts.firstOrNull()?.displayOriginatingAddress.orEmpty()
        val text = parts.joinToString("") { it.displayMessageBody.orEmpty() }
        val at = parts.firstOrNull()?.timestampMillis ?: System.currentTimeMillis()
        val pending = goAsync()
        scope.launch {
            try {
                SmsCatchUp.mark(context.applicationContext, text)
                // 2.5: a card charge is never a parcel; each pipeline keeps only what is its own
                val card = cards && com.rimon.smartfamily.smart.CardSpend.offer(context.applicationContext, text, sender, at)
                if (!card && ParcelInbox.smsOn(context)) ParcelInbox.process(context.applicationContext, text, sender, "SMS", at)
            } finally { pending.finish() }
        }
    }
}

/**
 * 2.3: reads the text of WhatsApp / e-mail notifications (only the apps the user chose) and passes it to the parcel
 * pipeline. Everything that is not about a parcel to collect is dropped immediately and never stored.
 */
class ParcelNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val ctx = applicationContext
        if (sbn.packageName !in ParcelInbox.appsOn(ctx)) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val ex = n.extras ?: return
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val texts = buildList {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)?.messages?.forEach { m -> m.text?.let { add(it.toString()) } }
            if (isEmpty()) {
                ex.getCharSequence(Notification.EXTRA_BIG_TEXT)?.let { add(it.toString()) }
                    ?: ex.getCharSequence(Notification.EXTRA_TEXT)?.let { add(it.toString()) }
                ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { add(it.toString()) }
            }
        }.distinct()
        val source = if (sbn.packageName.startsWith("com.whatsapp")) "WHATSAPP" else "EMAIL"
        scope.launch { texts.forEach { t -> ParcelInbox.process(ctx, if (source == "EMAIL") "$title\n$t" else t, title, source, sbn.postTime) } }
    }

    companion object {
        fun enabled(c: Context): Boolean {
            val flat = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners").orEmpty()
            return flat.contains(ComponentName(c, ParcelNotificationListener::class.java).flattenToString())
        }
    }
}

/** 2.3: "Share → SmartFamily" from any app: the shared text goes through the same checks, then the parcels screen opens. */
class ParcelShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        val subject = intent?.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty()
        val ctx = applicationContext
        scope.launch {
            val r = ParcelInbox.process(ctx, listOf(subject, text).filter { it.isNotBlank() }.joinToString("\n"), "", "SHARE")
            if (r == "ignored") ParcelInbox.notifyParcel(ctx, ctx.getString(com.rimon.smartfamily.R.string.pc_title), ctx.getString(com.rimon.smartfamily.R.string.pc_share_not_parcel))
        }
        startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "parcels").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
    }
}

object ParcelSmsScan {
    fun canRead(c: Context) = ContextCompat.checkSelfPermission(c, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
    fun canReceive(c: Context) = ContextCompat.checkSelfPermission(c, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED

    /** Looks at the SMS inbox of the last [days] days once; returns (added, to check). */
    suspend fun scan(c: Context, days: Int = 30): Pair<Int, Int> {
        if (!canRead(c)) return 0 to 0
        var added = 0; var review = 0
        val since = System.currentTimeMillis() - days * 86_400_000L
        inbox(c, since).forEach { (from, body, at) ->
            when (ParcelInbox.process(c, body, from, "SMS", at)) { "added" -> added++; "review" -> review++ }
        }
        return added to review
    }

    /** (sender, text, time) of the SMS inbox since [since]. */
    fun inbox(c: Context, since: Long): List<Triple<String, String, Long>> {
        if (!canRead(c)) return emptyList()
        val rows = mutableListOf<Triple<String, String, Long>>()
        c.contentResolver.query(Telephony.Sms.Inbox.CONTENT_URI, arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
            "${Telephony.Sms.DATE} > ?", arrayOf(since.toString()), "${Telephony.Sms.DATE} ASC")?.use { cur ->
            while (cur.moveToNext()) rows += Triple(cur.getString(0).orEmpty(), cur.getString(1).orEmpty(), cur.getLong(2))
        }
        return rows
    }
}
