package com.rimon.smartfamily.backup

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.room.withTransaction
import com.rimon.smartfamily.BuildConfig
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
import com.rimon.smartfamily.model.SchemaInfo
import com.rimon.smartfamily.sync.GeneratedBackup
import com.rimon.smartfamily.sync.clearGenerated
import com.rimon.smartfamily.sync.exportGenerated
import com.rimon.smartfamily.sync.restoreGenerated
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class BackupPayload(
    val schemaVersion: Int,
    val userId: String,
    val profiles: List<ProfileEntity> = emptyList(),
    val families: List<FamilyEntity> = emptyList(),
    val members: List<MemberEntity> = emptyList(),
    val invites: List<InviteEntity> = emptyList(),
    val moduleSettings: List<ModuleSettingEntity> = emptyList(),
    // Added in schema 2 (app 0.2.0); older backups simply have none.
    val lists: List<ShoppingListEntity> = emptyList(),
    val listItems: List<ListItemEntity> = emptyList(),
    val purchases: List<PurchaseEntity> = emptyList(),
    val inventory: List<InventoryItemEntity> = emptyList(),
    // Tables generated from scripts/tables.py (app 0.3.0 onwards).
    val generated: GeneratedBackup = GeneratedBackup(),
    // 0.6.0: this phone's private chat key and device id, so encrypted chats can be read after restore.
    val chatKeyset: String = "",
    val chatDeviceId: String = "",
    // 2.9: what is kept only on this phone — cards, rules, fixed names … and the settings of those screens (see LocalStore)
    val local: Map<String, String> = emptyMap(),
    val localPrefs: Map<String, Map<String, String>> = emptyMap(),
)

/** 2.9: the phone's own data that never reaches the server, so only a backup can bring it to a new phone. */
internal object LocalStore {
    /** Settings files, and the keys in them that belong to this phone only (permissions, what was already shown). */
    private val FILES = mapOf(
        "sf_finance" to setOf("rates_at", "rates_err"), "sf_aisles" to emptySet(), "sf_dates" to emptySet(), "sf_starred" to emptySet(), "sf_transcripts" to emptySet(),
        "sf_parcels" to setOf("sms", "nearby", "seen", "seen_at", "parsed_v"), "sf_parcel_rem" to setOf("sent"),
    )
    private fun skip(file: String, key: String) = FILES[file]!!.let { s -> key in s || s.any { key.startsWith(it + "_") } }

    fun exportPrefs(c: Context): Map<String, Map<String, String>> = FILES.keys.associateWith { f ->
        c.getSharedPreferences(f, Context.MODE_PRIVATE).all.filterKeys { !skip(f, it) }.mapNotNull { (k, v) ->
            when (v) {
                is Boolean -> "b:$v"; is Int -> "i:$v"; is Long -> "l:$v"; is Float -> "f:$v"; is String -> "s:$v"
                is Set<*> -> "S:" + org.json.JSONArray(v.map { it.toString() }).toString()
                else -> null
            }?.let { k to it }
        }.toMap()
    }.filterValues { it.isNotEmpty() }

    fun restorePrefs(c: Context, m: Map<String, Map<String, String>>) = m.filterKeys { it in FILES }.forEach { (f, values) ->
        val e = c.getSharedPreferences(f, Context.MODE_PRIVATE).edit()
        values.filterKeys { !skip(f, it) }.forEach { (k, t) ->
            val v = t.drop(2)
            when (t.take(2)) {
                "b:" -> e.putBoolean(k, v.toBoolean()); "i:" -> v.toIntOrNull()?.let { e.putInt(k, it) }; "l:" -> v.toLongOrNull()?.let { e.putLong(k, it) }
                "f:" -> v.toFloatOrNull()?.let { e.putFloat(k, it) }; "s:" -> e.putString(k, v)
                "S:" -> org.json.JSONArray(v).let { a -> e.putStringSet(k, (0 until a.length()).map { a.getString(it) }.toSet()) }
            }
        }
        e.commit()
    }
}

/** Unencrypted header: everything needed to derive the key, nothing about the content. */
@Serializable
data class BackupFile(
    val format: String = SchemaInfo.BACKUP_FORMAT,
    val formatVersion: Int = SchemaInfo.BACKUP_FORMAT_VERSION,
    val appVersion: String,
    val createdAt: Long,
    val kdf: String = "argon2id",
    val argonMemoryKb: Int,
    val argonIterations: Int,
    val argonParallelism: Int,
    val salt: String,
    val iv: String,
    val ciphertext: String,
)

class WrongPasswordException : Exception("Wrong backup password or damaged file")
class UnsupportedBackupException(msg: String) : Exception(msg)

/**
 * BAK-2: the whole local database in one file, encrypted with AES-256-GCM under a key derived
 * from the backup password with Argon2id. The file is useless without the password.
 */
class BackupManager(
    private val context: Context,
    private val db: AppDatabase,
    private val crypto: com.rimon.smartfamily.security.KeystoreCrypto,
    private val chatCrypto: () -> com.rimon.smartfamily.security.ChatCrypto,
) {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun export(uri: Uri, password: String, userId: String) = withContext(Dispatchers.IO) {
        require(password.length >= 8) { "Password too short" }
        val payload = BackupPayload(
            schemaVersion = SchemaInfo.DB_VERSION,
            userId = userId,
            profiles = db.profiles().all(),
            families = db.families().all(),
            members = db.members().all(),
            invites = db.invites().all(),
            moduleSettings = db.moduleSettings().all(),
            lists = db.lists().all(),
            listItems = db.listItems().all(),
            purchases = db.purchases().all(),
            inventory = db.inventory().all(),
            generated = exportGenerated(db),
            chatKeyset = chatCrypto().exportPrivate().orEmpty(),
            chatDeviceId = chatCrypto().deviceId,
            local = com.rimon.smartfamily.smart.CardSpend.BACKUP_KEYS.mapNotNull { k -> crypto.get(k)?.let { k to it } }.toMap(),
            localPrefs = LocalStore.exportPrefs(context),
        )
        val plain = json.encodeToString(BackupPayload.serializer(), payload).toByteArray(Charsets.UTF_8)
        val rnd = SecureRandom()
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val key = deriveKey(password, salt, MEMORY_KB, ITERATIONS, PARALLELISM)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(SchemaInfo.BACKUP_FORMAT.toByteArray())
        val file = BackupFile(
            appVersion = BuildConfig.VERSION_NAME,
            createdAt = System.currentTimeMillis(),
            argonMemoryKb = MEMORY_KB,
            argonIterations = ITERATIONS,
            argonParallelism = PARALLELISM,
            salt = b64(salt),
            iv = b64(iv),
            ciphertext = b64(cipher.doFinal(plain)),
        )
        context.contentResolver.openOutputStream(uri, "wt")!!.use {
            it.write(json.encodeToString(BackupFile.serializer(), file).toByteArray(Charsets.UTF_8))
        }
    }

    /** Reads and decrypts a backup without changing anything, so the UI can confirm first. */
    suspend fun read(uri: Uri, password: String): BackupPayload = inspect(uri, password).payload

    /** 2.5: what a backup file holds, read without changing anything on the phone. */
    data class Inspected(val appVersion: String, val createdAt: Long, val payload: BackupPayload) {
        val families get() = payload.families.filter { it.deletedAt == null }.map { it.name }
        /** item counts by kind (only kinds that have items). */
        val counts: Map<String, Int> get() {
            val m = linkedMapOf("lists" to payload.lists.size, "items" to payload.listItems.size, "inventory" to payload.inventory.size)
            runCatching {
                val g = kotlinx.serialization.json.Json.encodeToJsonElement(com.rimon.smartfamily.sync.GeneratedBackup.serializer(), payload.generated)
                (g as kotlinx.serialization.json.JsonObject).forEach { (k, v) -> m[k] = (v as? kotlinx.serialization.json.JsonArray)?.size ?: 0 }
            }
            m["cards"] = payload.local["card_cards"]?.let { runCatching { (kotlinx.serialization.json.Json.parseToJsonElement(it) as kotlinx.serialization.json.JsonArray).size }.getOrNull() } ?: 0
            return m.filterValues { it > 0 }
        }
        val total get() = counts.values.sum()
        val hasChatKey get() = payload.chatKeyset.isNotBlank()
    }

    suspend fun inspect(uri: Uri, password: String): Inspected = withContext(Dispatchers.IO) {
        val text = context.contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
        val file = runCatching { json.decodeFromString(BackupFile.serializer(), text) }
            .getOrElse { throw UnsupportedBackupException("Not a SmartFamily backup file") }
        if (file.format != SchemaInfo.BACKUP_FORMAT) throw UnsupportedBackupException("Not a SmartFamily backup file")
        if (file.formatVersion > SchemaInfo.BACKUP_FORMAT_VERSION) {
            throw UnsupportedBackupException("This backup was made by a newer app version (${file.appVersion}); update the app first")
        }
        val key = deriveKey(password, unb64(file.salt), file.argonMemoryKb, file.argonIterations, file.argonParallelism)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, unb64(file.iv)))
        cipher.updateAAD(SchemaInfo.BACKUP_FORMAT.toByteArray())
        val plain = runCatching { cipher.doFinal(unb64(file.ciphertext)) }.getOrElse { throw WrongPasswordException() }
        // BAK-8: older payload versions are upgraded here as the schema grows.
        Inspected(file.appVersion, file.createdAt, json.decodeFromString(BackupPayload.serializer(), plain.toString(Charsets.UTF_8)))
    }

    /** Replaces the local data with the backup; rows are marked dirty so they sync back up. */
    suspend fun restore(payload: BackupPayload) = withContext(Dispatchers.IO) {
        db.withTransaction {
            clearGenerated(db)
            db.inventory().clear(); db.purchases().clear(); db.listItems().clear(); db.lists().clear()
            db.moduleSettings().clear(); db.invites().clear(); db.members().clear()
            db.families().clear(); db.profiles().clear()
            db.profiles().upsertAll(payload.profiles.map { it.copy(dirty = true) })
            db.families().upsertAll(payload.families.map { it.copy(dirty = true) })
            db.members().upsertAll(payload.members.map { it.copy(dirty = true) })
            db.invites().upsertAll(payload.invites.map { it.copy(dirty = true) })
            db.moduleSettings().upsertAll(payload.moduleSettings.map { it.copy(dirty = true) })
            db.lists().upsertAll(payload.lists.map { it.copy(dirty = true) })
            db.listItems().upsertAll(payload.listItems.map { it.copy(dirty = true) })
            db.purchases().upsertAll(payload.purchases.map { it.copy(dirty = true) })
            db.inventory().upsertAll(payload.inventory.map { it.copy(dirty = true) })
            restoreGenerated(db, payload.generated)
        }
        if (payload.chatKeyset.isNotBlank() && payload.chatDeviceId.isNotBlank()) {
            runCatching { chatCrypto().importPrivate(payload.chatKeyset, payload.chatDeviceId) }
        }
        // 2.9 (an older backup simply has none: what is on the phone stays)
        payload.local.filterKeys { it in com.rimon.smartfamily.smart.CardSpend.BACKUP_KEYS }.forEach { (k, v) -> crypto.put(k, v) }
        LocalStore.restorePrefs(context, payload.localPrefs)
        com.rimon.smartfamily.smart.CardSpend.load(context)
    }

    private fun deriveKey(password: String, salt: ByteArray, memoryKb: Int, iterations: Int, parallelism: Int): ByteArray {
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withSalt(salt)
            .withMemoryAsKB(memoryKb)
            .withIterations(iterations)
            .withParallelism(parallelism)
            .build()
        val out = ByteArray(32)
        Argon2BytesGenerator().apply { init(params) }.generateBytes(password.toCharArray(), out)
        return out
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun unb64(s: String) = Base64.decode(s, Base64.NO_WRAP)

    companion object {
        // OWASP baseline for Argon2id: 19 MiB memory, 2 iterations, 1 lane.
        private const val MEMORY_KB = 19 * 1024
        private const val ITERATIONS = 2
        private const val PARALLELISM = 1
        const val MIME = "application/octet-stream"
        fun suggestedName(): String {
            val d = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
            return "smartfamily-backup-$d.sfbackup"
        }
    }
}
