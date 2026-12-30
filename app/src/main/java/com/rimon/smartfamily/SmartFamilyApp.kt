package com.rimon.smartfamily

import android.app.Application
import android.content.Context
import com.rimon.smartfamily.backup.BackupManager
import com.rimon.smartfamily.data.db.AppDatabase
import com.rimon.smartfamily.data.prefs.SettingsStore
import com.rimon.smartfamily.data.repo.FamilyRepository
import com.rimon.smartfamily.data.repo.ApplianceRepository
import com.rimon.smartfamily.data.repo.ChatRepository
import com.rimon.smartfamily.security.ChatCrypto
import com.rimon.smartfamily.data.repo.HomeLifeRepository
import com.rimon.smartfamily.smart.HomeConnectClient
import com.rimon.smartfamily.smart.SmartThingsClient
import com.rimon.smartfamily.data.repo.KitchenRepository
import com.rimon.smartfamily.data.repo.ShoppingRepository
import com.rimon.smartfamily.smart.ReminderWorker
import com.rimon.smartfamily.smart.ExpiryWorker
import com.rimon.smartfamily.smart.GeminiClient
import com.rimon.smartfamily.security.KeystoreCrypto
import com.rimon.smartfamily.sync.SupabaseApi
import com.rimon.smartfamily.sync.SyncEngine
import com.rimon.smartfamily.sync.SyncScheduler
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.onEach

/** Manual dependency container: one instance of each service for the whole app. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val crypto = KeystoreCrypto(appContext)
    val settings = SettingsStore(appContext)
    val db: AppDatabase = AppDatabase.open(appContext, crypto.databasePassphrase())
    val api = SupabaseApi(crypto) { settings.current().let { it.supabaseUrl to it.supabaseAnonKey } }
    val rejected = com.rimon.smartfamily.sync.Rejected(crypto, db)
    val sync = SyncEngine(db, api, settings, rejected)
    val families = FamilyRepository(db, settings) { SyncScheduler.requestSoon(appContext) }
    val backup = BackupManager(appContext, db, crypto) { chatCrypto }
    val shopping = ShoppingRepository(db) { SyncScheduler.requestSoon(appContext) }
    val homeLife = HomeLifeRepository(db) { SyncScheduler.requestSoon(appContext) }
    val kitchen = KitchenRepository(db, shopping) { SyncScheduler.requestSoon(appContext) }
    val appliances = ApplianceRepository(db, homeLife) { SyncScheduler.requestSoon(appContext) }
    val homeConnect = HomeConnectClient(crypto) { settings.current().homeConnectClientId }
    val smartThings = SmartThingsClient(crypto)
    val extras = com.rimon.smartfamily.data.repo.ExtrasRepository(db) { SyncScheduler.requestSoon(appContext) }
    val prices = com.rimon.smartfamily.data.repo.PriceRepository(db)
    val shares = com.rimon.smartfamily.data.repo.ShareRepository(db, api) { SyncScheduler.requestSoon(appContext) }
    val chatCrypto = ChatCrypto(crypto)
    val chat = ChatRepository(db, chatCrypto, api) { SyncScheduler.requestSoon(appContext) }
    init { sync.afterPull = { me -> chat.maintain(me); runCatching { com.rimon.smartfamily.sync.Push.register(appContext) }; runCatching { gemini.warm() }; runCatching { com.rimon.smartfamily.parcels.ParcelNearby.refresh(appContext) }; runCatching { com.rimon.smartfamily.CrashLog.upload(appContext, api) } } }
    val realtime = com.rimon.smartfamily.sync.Realtime(api)

    /** 3.2: this child's device was disconnected by the parents: the family's information leaves it, and it waits for a new code. */
    suspend fun forgetFamily() = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        realtime.stop()
        api.dropSession()
        settings.forgetAccount()
        db.clearAllTables()
        chat.forget(); chatCrypto.newIdentity()
        listOf("sf_push", "sf_chat", "sf_transcripts", "sf_starred").forEach { appContext.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().apply() }
        java.io.File(appContext.cacheDir, "chat").deleteRecursively()
        runCatching { androidx.core.app.NotificationManagerCompat.from(appContext).cancelAll() }
        runCatching { com.rimon.smartfamily.widget.Widgets.refresh(appContext) }
        runCatching { com.rimon.smartfamily.smart.Reminders.reschedule(appContext) }
        Unit
    }
    init { sync.onDisconnected = { forgetFamily() } }
    val gemini = GeminiClient(crypto, { settings.current().let { it.geminiModel to it.privacyMode } }, familyKey = {
        runCatching { db.homeEntrys().byKind(settings.current().activeFamilyId, "AI_KEY")?.body?.let { chat.decryptNote(it) } }.getOrNull()?.trim()?.ifBlank { null }
    })
}

class SmartFamilyApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        container = AppContainer(this)
        SyncScheduler.schedulePeriodic(this)
        ExpiryWorker.schedule(this)
        ReminderWorker.schedule(this)
        startLive()
    }

    /** 2.2 live chat: a realtime socket only while the app is on screen; each change pulls the chat tables. */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun startLive() {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
        androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onStart(owner: androidx.lifecycle.LifecycleOwner) {
                scope.launch { if (container.settings.current().supabaseConfigured) container.realtime.start() }
            }
            override fun onStop(owner: androidx.lifecycle.LifecycleOwner) { container.realtime.stop() }
        })
        scope.launch {
            // 3.1: only what changed is fetched; the chat tables always together (keys before messages)
            val chat = setOf("chats", "chat_keys", "chat_messages", "chat_reactions", "chat_reads", "parcels", "user_keys")
            val waiting = java.util.Collections.synchronizedSet(HashSet<String>())
            container.realtime.changes.onEach { waiting += it }.debounce(250).collect {
                val t = synchronized(waiting) { waiting.toSet().also { waiting.clear() } }
                container.sync.syncTables(t.filter { it !in chat }.toSet() + if (t.any { it in chat }) chat else emptySet())
                if (t.any { it in chat }) runCatching { com.rimon.smartfamily.smart.ChatNotifier.afterSync(this@SmartFamilyApp, container) }
                else runCatching { com.rimon.smartfamily.widget.Widgets.refresh(this@SmartFamilyApp) }
            }
        }
    }
}
