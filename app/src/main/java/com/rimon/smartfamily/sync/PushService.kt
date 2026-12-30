package com.rimon.smartfamily.sync

import android.content.Context
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.rimon.smartfamily.SmartFamilyApp
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject

/**
 * Instant chat messages (2.1.2) through Firebase Cloud Messaging, free.
 * The server sends only "chat X has something new" — never the text. This phone then syncs the chat
 * tables, decrypts on the phone and shows the usual notification, so end-to-end encryption is kept.
 */
class PushService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        runBlocking { withTimeoutOrNull(15_000) { Push.register(applicationContext, token) } }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        if (message.data["type"] == "test") { Push.onTestArrived(applicationContext); return }
        if (message.data["type"] == "parcel") { com.rimon.smartfamily.parcels.ParcelPush.onPush(applicationContext, message.data); return }
        val app = applicationContext as SmartFamilyApp
        // 3.2: someone asks to join, my request was approved, or my parents changed what is open for me
        if (message.data["type"] in setOf("join", "approved", "kid")) {
            runBlocking {
                withTimeoutOrNull(18_000) {
                    if (message.data["type"] == "kid") app.container.sync.syncTables(setOf("family_members", "kid_profiles")) else app.container.sync.syncNow()
                }
            }
            val r = com.rimon.smartfamily.R.string.jn_push_title
            when (message.data["type"]) {
                "join" -> com.rimon.smartfamily.smart.ChatNotifier.showText(applicationContext, getString(r), getString(com.rimon.smartfamily.R.string.jn_push_asks, message.data["name"].orEmpty()), 3003,
                    "family/" + message.data["family_id"].orEmpty())
                "approved" -> com.rimon.smartfamily.smart.ChatNotifier.showText(applicationContext, getString(r), getString(com.rimon.smartfamily.R.string.jn_push_approved), 3003)
            }
            return
        }
        if (message.data["type"] != "chat") return
        runBlocking {
            withTimeoutOrNull(18_000) {
                app.container.sync.syncTables(setOf("chats", "chat_keys", "chat_messages", "chat_reactions", "chat_reads"))
                runCatching { com.rimon.smartfamily.smart.ChatNotifier.afterSync(applicationContext, app.container) }
            }
        }
    }
}

object Push {
    /** 2.2 notification check: the server's test wake-up reached this phone — show a real notification. */
    fun onTestArrived(context: Context) {
        context.getSharedPreferences("sf_push", Context.MODE_PRIVATE).edit().putLong("test_at", System.currentTimeMillis()).apply()
        com.rimon.smartfamily.smart.ChatNotifier.showText(context, context.getString(com.rimon.smartfamily.R.string.nc_test_title), context.getString(com.rimon.smartfamily.R.string.nc_test_body))
    }
    fun lastTestAt(context: Context): Long = context.getSharedPreferences("sf_push", Context.MODE_PRIVATE).getLong("test_at", 0)
    fun registered(context: Context): Boolean = context.getSharedPreferences("sf_push", Context.MODE_PRIVATE).getString("sent", null) != null

    /** True when this build includes the Firebase setup (google-services.json was present at build time). */
    fun available(context: Context): Boolean = runCatching { com.google.firebase.FirebaseApp.getInstance() }.isSuccess ||
        runCatching { com.google.firebase.FirebaseApp.initializeApp(context) != null }.getOrDefault(false)

    /** Publishes this phone's push address for my account (only when it changed). Safe to call often. */
    suspend fun register(context: Context, known: String? = null) {
        if (!available(context)) return
        val c = (context.applicationContext as SmartFamilyApp).container
        val s = c.settings.current()
        if (s.userId.isBlank() || !c.api.isSignedIn) return
        val token = known ?: runCatching { FirebaseMessaging.getInstance().token.await() }.getOrNull() ?: return
        val prefs = context.getSharedPreferences("sf_push", Context.MODE_PRIVATE)
        val stamp = "${s.userId}|$token"
        if (prefs.getString("sent", null) == stamp) return
        val row = buildJsonArray {
            add(buildJsonObject {
                put("id", JsonPrimitive(c.chatCrypto.deviceId))
                put("user_id", JsonPrimitive(s.userId))
                put("token", JsonPrimitive(token))
                put("deleted_at", kotlinx.serialization.json.JsonNull)
            })
        }
        runCatching { c.api.upsert("push_tokens", row.toString(), "id") }.onSuccess { prefs.edit().putString("sent", stamp).apply() }
    }
}
