package com.rimon.smartfamily.parcels

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** 2.5: one-tap parcel answers from the home-screen widget and from notifications. */
class ParcelActionReceiver : BroadcastReceiver() {
    companion object {
        const val COLLECT = "com.rimon.smartfamily.parcel.COLLECT"
        const val ON_MY_WAY = "com.rimon.smartfamily.parcel.ON_MY_WAY"
        const val DISMISS = "com.rimon.smartfamily.parcel.DISMISS"
        private const val ID = "parcel_id"
        private const val NOTE = "notification"

        fun intent(c: Context, action: String, parcelId: String, notificationId: Int = 0): PendingIntent = PendingIntent.getBroadcast(
            c, (action + parcelId).hashCode(),
            Intent(c, ParcelActionReceiver::class.java).setAction(action).putExtra(ID, parcelId).putExtra(NOTE, notificationId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(ID) ?: return
        val note = intent.getIntExtra(NOTE, 0)
        if (note != 0) runCatching { NotificationManagerCompat.from(context).cancel(ParcelInbox.notificationId(note)) }
        val done = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    COLLECT -> ParcelInbox.markCollected(context.applicationContext, id)
                    ON_MY_WAY -> ParcelInbox.markOnMyWay(context.applicationContext, id)
                }
            } finally { done.finish() }
        }
    }
}
