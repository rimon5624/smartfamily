package com.rimon.smartfamily.smart

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.rimon.smartfamily.R
import com.rimon.smartfamily.SmartFamilyApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** A shop the user saved while being there. */
@Serializable
data class ShopPlace(val id: String, val name: String, val lat: Double, val lng: Double)

/** 3.1: "you arrived at the supermarket" → what is missing. The places stay on this phone, encrypted; the phone's own geofencing is used (free). */
object ShopPlaces {
    const val PREFIX = "shop:"
    const val KEY = "shop_places"
    private val ser = ListSerializer(ShopPlace.serializer())
    private val _places = MutableStateFlow<List<ShopPlace>>(emptyList())
    val places = _places.asStateFlow()

    private fun crypto(c: Context) = (c.applicationContext as SmartFamilyApp).container.crypto
    fun load(c: Context): List<ShopPlace> { _places.value = runCatching { crypto(c).get(KEY)?.let { Json.decodeFromString(ser, it) } }.getOrNull().orEmpty(); return _places.value }
    private suspend fun save(c: Context, l: List<ShopPlace>) { crypto(c).put(KEY, Json.encodeToString(ser, l)); _places.value = l; com.rimon.smartfamily.parcels.ParcelNearby.refresh(c) }

    fun hasFine(c: Context) = ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun hasBackground(c: Context) = Build.VERSION.SDK_INT < 29 || ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Saves where the phone is now. false = the location is not known. */
    @SuppressLint("MissingPermission")
    suspend fun addHere(c: Context, name: String): Boolean {
        if (!hasFine(c)) return false
        val at = runCatching { LocationServices.getFusedLocationProviderClient(c).getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null).await() }.getOrNull() ?: return false
        save(c, load(c) + ShopPlace(java.util.UUID.randomUUID().toString(), name.trim(), at.latitude, at.longitude))
        return true
    }
    suspend fun remove(c: Context, id: String) = save(c, load(c).filterNot { it.id == id })

    fun fences(c: Context): List<Geofence> = load(c).take(15).map { p ->
        Geofence.Builder().setRequestId(PREFIX + p.id).setCircularRegion(p.lat, p.lng, 150f).setExpirationDuration(Geofence.NEVER_EXPIRE).setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER).build()
    }

    /** At a saved shop: the open items, at most once in 3 hours, never on Shabbat or a holiday. Returns the text that was shown. */
    suspend fun arrived(c: Context, id: String, now: Long = System.currentTimeMillis()): String? {
        val k = (c.applicationContext as SmartFamilyApp).container
        val p = load(c).firstOrNull { it.id == id } ?: return null
        val s = k.settings.current()
        if (s.activeFamilyId.isBlank() || Zmanim.isHolyTime(Cities.byKey(s.zmanimCity))) return null
        val prefs = c.getSharedPreferences("sf_shops", Context.MODE_PRIVATE)
        if (now - prefs.getLong("at_$id", 0L) < 3 * 3_600_000L) return null
        val items = k.db.listItems().observeMissing(s.activeFamilyId).first()
        if (items.isEmpty()) return null
        prefs.edit().putLong("at_$id", now).apply()
        val text = items.take(12).joinToString(", ") + if (items.size > 12) " +${items.size - 12}" else ""
        FinanceReminders.show(c, "shopping", c.getString(R.string.mod_shopping), c.getString(R.string.sp_arrived, p.name, items.size), text, "shopping", 7480)
        return text
    }
}
