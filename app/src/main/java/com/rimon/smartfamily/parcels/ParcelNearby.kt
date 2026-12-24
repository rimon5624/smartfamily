package com.rimon.smartfamily.parcels

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.rimon.smartfamily.R
import com.rimon.smartfamily.SmartFamilyApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 2.3 "you are near": when a family member passes a pick-up point where a parcel is waiting, their phone says so.
 * Uses the phone's own geofencing (free, battery-friendly); only parcels whose place could be found on the map.
 */
object ParcelNearby {
    private const val RADIUS = 350f

    fun hasPermissions(c: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val bg = Build.VERSION.SDK_INT < 29 || ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine && bg
    }

    private fun pending(c: Context) = PendingIntent.getBroadcast(c, 7300, Intent(c, ParcelGeofenceReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)

    /** Re-registers the areas of all waiting parcels (after a sync, an addition or a change). */
    @SuppressLint("MissingPermission")
    suspend fun refresh(c: Context) {
        val client = runCatching { LocationServices.getGeofencingClient(c) }.getOrNull() ?: return
        runCatching { client.removeGeofences(pending(c)) }
        if (!hasPermissions(c)) return
        val shops = com.rimon.smartfamily.smart.ShopPlaces.fences(c)   // 3.1: saved supermarkets
        val k = (c.applicationContext as SmartFamilyApp).container
        val fences = shops + (if (!ParcelInbox.nearbyOn(c)) emptyList() else k.db.parcels().waiting().mapNotNull { p ->
            val d = ParcelInbox.details(c, p) ?: return@mapNotNull null
            if (d.lat == null || d.lng == null) return@mapNotNull null
            Geofence.Builder().setRequestId(p.id).setCircularRegion(d.lat, d.lng, RADIUS)
                .setExpirationDuration(21L * 86_400_000L).setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_DWELL).setLoiteringDelay(4 * 60_000).build()
        }).take(90 - shops.size)
        if (fences.isEmpty()) return
        val req = GeofencingRequest.Builder().setInitialTrigger(0).addGeofences(fences).build()
        runCatching { client.addGeofences(req, pending(c)) }
    }
}

class ParcelGeofenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ev = GeofencingEvent.fromIntent(intent) ?: return
        if (ev.hasError()) return
        val dwell = ev.geofenceTransition == Geofence.GEOFENCE_TRANSITION_DWELL
        if (!dwell && ev.geofenceTransition != Geofence.GEOFENCE_TRANSITION_ENTER) return
        val ids = ev.triggeringGeofences?.map { it.requestId }.orEmpty()
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                if (!dwell) ids.filter { it.startsWith(com.rimon.smartfamily.smart.ShopPlaces.PREFIX) }.forEach { com.rimon.smartfamily.smart.ShopPlaces.arrived(context.applicationContext, it.removePrefix(com.rimon.smartfamily.smart.ShopPlaces.PREFIX)) }
                val k = (context.applicationContext as SmartFamilyApp).container
                val here = ids.mapNotNull { k.db.parcels().get(it) }.filter { it.deletedAt == null && it.status != "COLLECTED" }
                if (here.isEmpty()) return@launch
                val d = here.mapNotNull { ParcelInbox.details(context, it) }
                val place = d.firstOrNull()?.let { it.place.ifBlank { it.address } }.orEmpty()
                val codes = d.mapNotNull { it.code.takeIf { c -> c.isNotBlank() } }.joinToString(", ")
                val first = here.first()
                val nid = ("near" + first.id).hashCode()
                if (dwell) {
                    // 2.5: a few minutes at the pick-up point — ask, with one-tap answers
                    ParcelInbox.notifyParcel(context, context.getString(R.string.pc_n_dwell_title),
                        d.firstOrNull()?.let { ParcelInbox.describe(context, it) } ?: place, id = nid,
                        actions = listOf(
                            context.getString(R.string.pc_collected) to ParcelActionReceiver.intent(context, ParcelActionReceiver.COLLECT, first.id, nid),
                            context.getString(R.string.pc_n_not_yet) to ParcelActionReceiver.intent(context, ParcelActionReceiver.DISMISS, first.id, nid),
                        ))
                } else {
                    ParcelInbox.notifyParcel(context, context.getString(R.string.pc_n_near_title, here.size),
                        listOf(place, if (codes.isNotBlank()) context.getString(R.string.pc_code_short, codes) else "").filter { it.isNotBlank() }.joinToString(" · "), id = nid,
                        actions = if (here.size == 1) listOf(context.getString(R.string.pc_collected) to ParcelActionReceiver.intent(context, ParcelActionReceiver.COLLECT, first.id, nid)) else emptyList())
                }
            } finally { pending.finish() }
        }
    }
}
