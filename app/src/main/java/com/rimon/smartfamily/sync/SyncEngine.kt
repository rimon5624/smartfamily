package com.rimon.smartfamily.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.room.withTransaction
import com.rimon.smartfamily.SmartFamilyApp
import com.rimon.smartfamily.data.db.AppDatabase
import com.rimon.smartfamily.data.db.FamilyEntity
import com.rimon.smartfamily.data.db.InventoryItemEntity
import com.rimon.smartfamily.data.db.InviteEntity
import com.rimon.smartfamily.data.db.ListItemEntity
import com.rimon.smartfamily.data.db.MemberEntity
import com.rimon.smartfamily.data.db.ModuleSettingEntity
import com.rimon.smartfamily.data.db.ProfileEntity
import com.rimon.smartfamily.data.db.PurchaseEntity
import com.rimon.smartfamily.data.db.ShoppingListEntity
import com.rimon.smartfamily.data.prefs.SettingsStore
import com.rimon.smartfamily.model.AppModule
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.TimeUnit

/** One synced table: how to read local changes, write server rows and mark rows clean. */
internal class TableSync<T>(
    val table: String,
    val onConflict: String,
    val serializer: KSerializer<T>,
    val dirty: suspend () -> List<T>,
    val keyOf: (T) -> String,
    val markClean: suspend (List<String>) -> Unit,
    val applyServer: suspend (List<T>) -> Unit,
    val serverUpdatedAt: (T) -> Long,
) {
    private val listSer = ListSerializer(serializer)
    /** Runs a check-and-write as one step in the database (set by the engine). */
    var atomic: suspend (suspend () -> Unit) -> Unit = { it() }
    /** 3.0: a row the server refused (table, key column, key, the row, the reason), and rows that arrived. */
    var onRejected: (String, String, String, String, String) -> Unit = { _, _, _, _, _ -> }
    var onArrived: (String, List<String>) -> Unit = { _, _ -> }

    /** 2.9: only rows that are still exactly as they were sent are "clean"; one that was changed meanwhile is sent again next time. */
    private suspend fun sent(rows: List<T>) = atomic {
        val now = dirty().toHashSet()
        markClean(rows.filter { it in now }.map(keyOf))
    }
    /** 2.9: a row with a change that was not sent yet is not overwritten by the server's older copy. */
    private suspend fun received(rows: List<T>) = atomic {
        val waiting = dirty().map(keyOf).toHashSet()
        applyServer(rows.filterNot { keyOf(it) in waiting })
    }

    suspend fun push(api: SupabaseApi) {
        val rows = dirty()
        if (rows.isEmpty()) return
        try {
            rows.chunked(200).forEach { chunk ->
                api.upsert(table, api.json.encodeToString(listSer, chunk), onConflict)
                sent(chunk)
                onArrived(table, chunk.map(keyOf))
            }
        } catch (e: SupabaseException) {
            if (!e.isRejection) throw e
            // A row was refused (usually row-level security): push one by one and let the
            // server copy win for refused rows, so one bad row never blocks the rest.
            dirty().forEach { row ->
                val json = api.json.encodeToString(listSer, listOf(row))
                try {
                    api.upsert(table, json, onConflict)
                    onArrived(table, listOf(keyOf(row)))
                } catch (single: SupabaseException) {
                    if (!single.isRejection) throw single
                    onRejected(table, onConflict, keyOf(row), json, single.message.orEmpty())
                }
                sent(listOf(row))
            }
        }
    }

    /** Pulls rows changed since the last pull; returns them as plain objects. */
    suspend fun pull(api: SupabaseApi, settings: SettingsStore): List<Any?> {
        val all = mutableListOf<Any?>()
        var since = settings.lastPull(table)
        while (true) {
            val rows = api.json.decodeFromString(listSer, api.changedSince(table, since))
            if (rows.isEmpty()) break
            received(rows)
            all.addAll(rows)
            // a full page may end in the middle of rows with the same time: read that time again, so none is skipped
            val last = rows.maxOf { serverUpdatedAt(it) }
            since = if (rows.size >= 500 && last - 1 > since) last - 1 else last
            settings.setLastPull(table, since)
            if (rows.size < 500) break
        }
        return all
    }
}

/**
 * Offline-first sync (ARC-2): local edits are written to Room with dirty = true; the engine
 * pushes dirty rows, then pulls everything the server changed since the last pull.
 * Conflicts: the last write to reach the server wins (DM-1); the server stamps updated_at.
 */
class SyncEngine(
    private val db: AppDatabase,
    private val api: SupabaseApi,
    private val settings: SettingsStore,
    val rejected: Rejected? = null,
) {
    /** Work to do after every full pull (set by the app container: chat membership and keys). */
    var afterPull: (suspend (String) -> Unit)? = null

    /** 3.2: called on a child's device after the parents disconnected it or removed the profile. */
    var onDisconnected: (suspend () -> Unit)? = null

    private val mutex = Mutex()

    /** A child's device asks first whether it is still connected. Without a network nothing is decided. */
    private suspend fun stillConnected(): Boolean {
        if (!settings.current().childDevice) return true
        val a = try { api.myAccess() } catch (e: SupabaseException) {
            // the session itself was ended: it cannot be renewed any more
            if (e.code in 400..403 && (e.reason.contains("refresh_token") || e.reason.contains("session") || e.reason.contains("user_not_found") ||
                    e.message.orEmpty().contains("refresh token", true))) return false
            throw e
        }
        return a.live && a.families.any { it.state == "ACTIVE" }
    }

    /**
     * 3.2: on a child's phone, what the parents closed is deleted from the phone (not from the family), and what they opened is
     * fetched from the beginning. Returns true when something was opened. The server refuses closed areas anyway.
     */
    private suspend fun followSwitches(me: String): Boolean {
        val mine = db.members().all().filter { it.userId == me && it.role == "CHILD" && it.deletedAt == null }
        if (mine.isEmpty()) return false
        val again = HashSet<String>()
        mine.forEach { m ->
            val open = com.rimon.smartfamily.model.KidAccess.modulesOf(
                (db.kidProfiles().get(m.id) ?: com.rimon.smartfamily.data.db.KidProfileEntity(id = m.id, familyId = m.familyId)).modules)
            val before = settings.kidOpen(m.id)?.let { com.rimon.smartfamily.model.KidAccess.modulesOf(it) }
            val all = com.rimon.smartfamily.model.KidAccess.TABLES
            val closed = all.filterKeys { it !in open }.values.flatten()
            db.withTransaction {
                val w = db.openHelper.writableDatabase
                closed.forEach { t -> w.execSQL("DELETE FROM `$t` WHERE familyId = ?", arrayOf(m.familyId)) }
                if (AppModule.KNOWLEDGE !in open) w.execSQL("DELETE FROM home_entries WHERE familyId = ? AND section = 'KNOWLEDGE'", arrayOf(m.familyId))
                if (AppModule.HOME_BOOK !in open) w.execSQL("DELETE FROM home_entries WHERE familyId = ? AND section != 'KNOWLEDGE'", arrayOf(m.familyId))
            }
            settings.resetPulls(closed)
            if (before != null) {
                val opened = open - before
                again += opened.flatMap { all[it].orEmpty() }
                if (AppModule.KNOWLEDGE in opened || AppModule.HOME_BOOK in opened) again += "home_entries"
            }
            settings.setKidOpen(m.id, open.joinToString(",") { it.key })
        }
        if (again.isEmpty()) return false
        settings.resetPulls(again.toList())
        return true
    }

    /** 3.2: a child's profile got its own account: chores, points and chats that this phone still keeps under the old id move to it. */
    private fun followLinkedChildren(changed: List<Any?>) {
        changed.filterIsInstance<MemberEntity>().filter { it.role == "CHILD" && !it.userId.startsWith("child-") }.forEach { m ->
            com.rimon.smartfamily.data.db.LocalRepair.replaceUserId(db.openHelper.writableDatabase, "child-" + m.userId, m.userId)
        }
    }

    private val tables: List<TableSync<*>> = handwrittenTables() + generatedTableSyncs(db)

    private fun handwrittenTables(): List<TableSync<*>> = listOf(
        TableSync(
            "profiles", "id", ProfileEntity.serializer(),
            { db.profiles().dirty() }, { it.id }, { db.profiles().markClean(it) },
            { rows -> db.profiles().upsertAll(rows.map { it.copy(dirty = false) }) }, { it.updatedAt },
        ),
        TableSync(
            "families", "id", FamilyEntity.serializer(),
            { db.families().dirty() }, { it.id }, { db.families().markClean(it) },
            { rows -> db.families().upsertAll(rows.map { it.copy(dirty = false) }) }, { it.updatedAt },
        ),
        TableSync(
            "family_members", "id", MemberEntity.serializer(),
            { db.members().dirty() }, { it.id }, { db.members().markClean(it) },
            { rows -> db.members().upsertAll(rows.map { it.copy(dirty = false) }) }, { it.updatedAt },
        ),
        TableSync(
            "invites", "code", InviteEntity.serializer(),
            { db.invites().dirty() }, { it.code }, { db.invites().markClean(it) },
            { rows -> db.invites().upsertAll(rows.map { it.copy(dirty = false) }) }, { it.updatedAt },
        ),
        TableSync(
            "module_settings", "id", ModuleSettingEntity.serializer(),
            { db.moduleSettings().dirty() }, { it.id }, { db.moduleSettings().markClean(it) },
            { rows -> db.moduleSettings().upsertAll(rows.map { it.copy(dirty = false) }) }, { it.updatedAt },
        ),
        TableSync(
            "shopping_lists", "id", ShoppingListEntity.serializer(),
            { db.lists().dirty() }, { it.id }, { db.lists().markClean(it) },
            { rows -> db.lists().upsertAll(rows.map { it.copy(dirty = false) }) }, { it.updatedAt },
        ),
        TableSync(
            "list_items", "id", ListItemEntity.serializer(),
            { db.listItems().dirty() }, { it.id }, { db.listItems().markClean(it) },
            { rows -> db.listItems().upsertAll(rows.map { it.copy(dirty = false) }) }, { it.updatedAt },
        ),
        TableSync(
            "purchase_history", "id", PurchaseEntity.serializer(),
            { db.purchases().dirty() }, { it.id }, { db.purchases().markClean(it) },
            { rows -> db.purchases().upsertAll(rows.map { it.copy(dirty = false) }) }, { it.updatedAt },
        ),
        TableSync(
            "inventory_items", "id", InventoryItemEntity.serializer(),
            { db.inventory().dirty() }, { it.id }, { db.inventory().markClean(it) },
            { rows -> db.inventory().upsertAll(rows.map { it.copy(dirty = false) }) }, { it.updatedAt },
        ),
    )

    init {
        tables.forEach { t ->
            t.atomic = { block -> db.withTransaction { block() } }
            rejected?.let { r -> t.onRejected = r::add; t.onArrived = r::arrived }
        }
    }

    val tableNames: List<String> get() = tables.map { it.table }

    /** 2.5: changes made on this phone that have not reached the server yet (all synced tables). */
    fun pendingCount(): Int = tables.sumOf { t ->
        runCatching {
            db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM `${t.table}` WHERE dirty = 1").use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        }.getOrDefault(0)
    }

    /**
     * Quick sync of a few tables only, used every few seconds while a shared list is open
     * (SHP-9), so both phones see ticks almost at once without syncing everything.
     */
    suspend fun syncTables(names: Set<String>): Result<Unit> = mutex.withLock {
        val s = settings.current()
        if (!s.supabaseConfigured || !api.isSignedIn) return Result.success(Unit)
        runCatching {
            tables.filter { it.table in names }.forEach { it.push(api) }
            tables.filter { it.table in names }.forEach { val got = it.pull(api, settings); if (it.table == "family_members") followLinkedChildren(got) }
            if (("kid_profiles" in names || "family_members" in names) && followSwitches(s.userId)) pullAll(s.userId)
            Unit
        }
    }

    suspend fun syncNow(): Result<Unit> = mutex.withLock {
        val s = settings.current()
        if (!s.supabaseConfigured || !api.isSignedIn) return Result.success(Unit)
        val result = runCatching {
            if (!stillConnected()) { onDisconnected?.invoke(); return@runCatching }
            repairOnce(s.userId)
            tables.forEach { it.push(api) }
            val membershipChanged = pullAll(s.userId)
            // A membership that just became active makes older rows visible: pull everything again.
            if (membershipChanged) {
                settings.resetPulls(tableNames)
                pullAll(s.userId)
            }
            if (followSwitches(s.userId)) pullAll(s.userId)
            // chats follow the family; keys reach every member device (2.1.2)
            try { afterPull?.invoke(s.userId) } catch (_: Exception) { }
            Unit
        }
        settings.setSyncResult(System.currentTimeMillis(), result.exceptionOrNull()?.message ?: "")
        result
    }

    /**
     * 2.0.1 one-time repair: before the server permissions were fixed, refused rows were marked as sent and
     * never reached the cloud, and some tables kept the temporary pre-sign-in id. Fix the ids, then send everything again.
     */
    private suspend fun repairOnce(me: String) {
        if (me.isBlank() || settings.current().repairedV201) return
        val w = db.openHelper.writableDatabase
        com.rimon.smartfamily.data.db.LocalRepair.findLeftoverId(w, me)?.let { com.rimon.smartfamily.data.db.LocalRepair.replaceUserId(w, it, me) }
        com.rimon.smartfamily.data.db.LocalRepair.markAllDirty(w)
        settings.resetPulls(tableNames)
        settings.setRepairedV201()
    }

    /** Returns true when one of the user's own membership rows changed. */
    private suspend fun pullAll(userId: String): Boolean {
        var membershipChanged = false
        tables.forEach { t ->
            val changed = t.pull(api, settings)
            if (t.table == "family_members") {
                followLinkedChildren(changed)
                membershipChanged = membershipChanged ||
                    changed.filterIsInstance<MemberEntity>().any { it.userId == userId }
            }
        }
        return membershipChanged
    }

    /** Joins a family with an invite code; the membership waits for admin approval (FAM-2). */
    suspend fun joinWithCode(code: String, displayName: String): Result<Unit> = runCatching {
        val r = api.rpc(
            "join_family",
            buildJsonObject {
                put("p_code", code.trim().uppercase())
                put("p_display_name", displayName)
            },
        ).trim().trim('"')
        // 2.2: the server limits wrong codes (5 per 15 minutes) and answers instead of failing
        if (r == "ERR:too_many") throw java.io.IOException("Too many wrong codes. Try again in 15 minutes.")
        if (r == "ERR:not_found") throw java.io.IOException("Invite code not found")
        syncNow().getOrThrow()
    }
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as SmartFamilyApp
        val ok = app.container.sync.syncNow().isSuccess
        runCatching { com.rimon.smartfamily.smart.ChatNotifier.afterSync(applicationContext, app.container) }
        return if (ok) Result.success() else Result.retry()
    }
}

object SyncScheduler {
    private const val PERIODIC = "sf_sync_periodic"
    private const val ONCE = "sf_sync_once"

    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun schedulePeriodic(context: Context) {
        val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(network).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    /** Debounced one-off sync after a local change; runs as soon as there is a network. */
    fun requestSoon(context: Context) {
        com.rimon.smartfamily.smart.Reminders.reschedule(context) // 2.8: the next reminder may have changed
        val req = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(network)
            .setInitialDelay(3, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(ONCE, ExistingWorkPolicy.REPLACE, req)
    }
}
