package com.rimon.smartfamily.smart

import android.content.Context
import com.rimon.smartfamily.R
import com.rimon.smartfamily.SmartFamilyApp
import com.rimon.smartfamily.security.KeystoreCrypto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

object CardSpend {
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val _pending = MutableStateFlow<List<CardCharge>>(emptyList())
    val pending: StateFlow<List<CardCharge>> = _pending

    private fun prefs(c: Context) = c.getSharedPreferences("sf_card_spend", Context.MODE_PRIVATE)
    fun enabled(c: Context) = prefs(c).getBoolean("on", false)
    fun setEnabled(c: Context, on: Boolean) = prefs(c).edit().putBoolean("on", on).apply()

    private fun crypto(c: Context): KeystoreCrypto = (c.applicationContext as SmartFamilyApp).container.crypto
    fun load(c: Context) {
        _pending.value = runCatching {
            crypto(c).get("card_pending")?.let { json.decodeFromString<List<CardCharge>>(it) }
        }.getOrNull().orEmpty().filter { System.currentTimeMillis() - it.at < 45L * 86_400_000L }
    }
    private fun save(c: Context, list: List<CardCharge>) {
        val keep = list.sortedByDescending { it.at }.take(60)
        crypto(c).put("card_pending", json.encodeToString(kotlinx.serialization.builtins.ListSerializer(CardCharge.serializer()), keep))
        _pending.value = keep
    }

    /** From the SMS receiver: keeps a charge for approval and tells the user. */
    suspend fun offer(c: Context, text: String, sender: String, at: Long): Boolean = lock.withLock {
        if (!enabled(c)) return false
        val ch = CardSmsParser.parse(text, sender, at) ?: return false
        load(c)
        // the same charge from two SIMs / a repeated SMS
        if (_pending.value.any { it.amount == ch.amount && it.merchant == ch.merchant && kotlin.math.abs(it.at - ch.at) < 10 * 60_000L }) return false
        val fam = (c.applicationContext as SmartFamilyApp).container.settings.current().activeFamilyId
        save(c, _pending.value + ch.copy(familyId = fam))
        notify(c, c.getString(R.string.cs_n_title), c.getString(R.string.cs_n_body, format(ch), ch.merchant.ifBlank { c.getString(R.string.cs_unknown_merchant) }))
        true
    }

    private fun notify(c: Context, title: String, text: String) {
        if (android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(c, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val nm = c.getSystemService(android.app.NotificationManager::class.java)
        nm.createNotificationChannel(android.app.NotificationChannel("money", c.getString(R.string.mod_budget), android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val open = android.app.PendingIntent.getActivity(c, 7300,
            android.content.Intent(c, com.rimon.smartfamily.MainActivity::class.java).putExtra(com.rimon.smartfamily.MainActivity.EXTRA_ROUTE, "budget")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        val n = androidx.core.app.NotificationCompat.Builder(c, "money").setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(text)
            .setContentIntent(open).setAutoCancel(true).build()
        runCatching { androidx.core.app.NotificationManagerCompat.from(c).notify(7301, n) }
    }

    fun setCategory(c: Context, id: String, category: String) { load(c); save(c, _pending.value.map { if (it.id == id) it.copy(category = category) else it }) }
    fun remove(c: Context, id: String) { load(c); save(c, _pending.value.filterNot { it.id == id }) }

    fun format(ch: CardCharge): String = when (ch.currency) {
        "USD" -> "$" + "%.2f".format(ch.amount); "EUR" -> "€" + "%.2f".format(ch.amount); "GBP" -> "£" + "%.2f".format(ch.amount)
        else -> "₪" + "%.2f".format(ch.amount).removeSuffix(".00")
    }
}
