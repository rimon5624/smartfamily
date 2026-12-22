package com.rimon.smartfamily.smart

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/** 2.8: foreign charges in shekels, by the European Central Bank's daily rate (frankfurter.dev — free, no key). Kept for a day. */
object Fx {
    suspend fun rate(c: Context, currency: String): Double? {
        if (currency == "ILS") return 1.0
        val p = c.getSharedPreferences("sf_fx", Context.MODE_PRIVATE)
        val kept = p.getFloat(currency, 0f).toDouble().takeIf { it > 0 }
        if (kept != null && System.currentTimeMillis() - p.getLong("$currency@", 0L) < 24 * 3_600_000L) return kept
        val fresh = withContext(Dispatchers.IO) {
            runCatching {
                val con = URL("https://api.frankfurter.dev/v1/latest?base=$currency&symbols=ILS").openConnection() as HttpURLConnection
                con.connectTimeout = 3_000; con.readTimeout = 3_000
                val t = con.inputStream.bufferedReader().use { it.readText() }
                con.disconnect()
                parse(t)
            }.getOrNull()
        }
        if (fresh != null) p.edit().putFloat(currency, fresh.toFloat()).putLong("$currency@", System.currentTimeMillis()).apply()
        // without a network: a rate of the last two weeks is still a fair estimate
        return fresh ?: kept?.takeIf { System.currentTimeMillis() - p.getLong("$currency@", 0L) < 14 * 86_400_000L }
    }
    fun parse(json: String): Double? = Regex("\"ILS\"\\s*:\\s*([0-9.]+)").find(json)?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it in 0.5..50.0 }
}
