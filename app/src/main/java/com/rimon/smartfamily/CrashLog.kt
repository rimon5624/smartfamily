package com.rimon.smartfamily

import android.content.Context
import android.os.Build
import java.io.File

/**
 * If the app crashes, the error is saved on the phone (nothing is sent anywhere) and shown on the
 * next start, so it can be copied and sent to whoever maintains the app.
 */
object CrashLog {
    private fun file(c: Context) = File(c.filesDir, "last_crash.txt")

    fun install(c: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                file(c).writeText(
                    "SmartFamily ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE} · ${Build.MANUFACTURER} ${Build.MODEL}\n" +
                        "Thread: ${t.name}\n\n" + e.stackTraceToString().take(12_000)
                )
                file(c).copyTo(pendingFile(c), overwrite = true)
                c.getSharedPreferences("sf_crash", Context.MODE_PRIVATE).edit().putLong("last", System.currentTimeMillis()).commit()
            }
            previous?.uncaughtException(t, e)
        }
    }

    // 2.5: the last crash is also sent (once) to the family server, so it can be fixed without anyone reporting it.
    // Only the app version, Android version, phone model and the technical stack trace — no family data.
    private fun pendingFile(c: Context) = File(c.filesDir, "crash_to_send.txt")
    fun sendEnabled(c: Context) = c.getSharedPreferences("sf_crash", Context.MODE_PRIVATE).getBoolean("send", true)
    fun setSendEnabled(c: Context, on: Boolean) = c.getSharedPreferences("sf_crash", Context.MODE_PRIVATE).edit().putBoolean("send", on).apply()
    fun lastAt(c: Context) = c.getSharedPreferences("sf_crash", Context.MODE_PRIVATE).getLong("last", 0L)

    suspend fun upload(c: Context, api: com.rimon.smartfamily.sync.SupabaseApi) {
        val f = pendingFile(c)
        if (!f.exists()) return
        if (!sendEnabled(c) || !api.isSignedIn) { if (!sendEnabled(c)) f.delete(); return }
        val text = runCatching { f.readText() }.getOrNull() ?: return
        val row = kotlinx.serialization.json.buildJsonObject {
            put("app_version", kotlinx.serialization.json.JsonPrimitive(BuildConfig.VERSION_NAME))
            put("android_sdk", kotlinx.serialization.json.JsonPrimitive(Build.VERSION.SDK_INT))
            put("device", kotlinx.serialization.json.JsonPrimitive("${Build.MANUFACTURER} ${Build.MODEL}".take(80)))
            put("report", kotlinx.serialization.json.JsonPrimitive(text.take(12_000)))
        }
        runCatching { api.insert("crash_reports", row.toString()) }.onSuccess { f.delete() }
    }

    fun take(c: Context): String? = file(c).takeIf { it.exists() }?.let { f -> runCatching { f.readText() }.getOrNull().also { f.delete() } }
}
