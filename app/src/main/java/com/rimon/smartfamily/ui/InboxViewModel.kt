package com.rimon.smartfamily.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rimon.smartfamily.R
import com.rimon.smartfamily.SmartFamilyApp
import com.rimon.smartfamily.data.db.ApplianceEntity
import com.rimon.smartfamily.data.db.ChatEntity
import com.rimon.smartfamily.data.db.HomeEntryEntity
import com.rimon.smartfamily.data.repo.ChatRepository
import com.rimon.smartfamily.data.repo.MessagePayload
import com.rimon.smartfamily.share.Shared
import com.rimon.smartfamily.share.ShareInbox
import com.rimon.smartfamily.share.SharedFile
import com.rimon.smartfamily.smart.Ics
import com.rimon.smartfamily.sync.SupabaseException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** A file attached to a document: where its encrypted copy is, and the key that opens it. */
@Serializable data class EntryFile(val path: String, val key: String, val name: String, val mime: String, val size: Long = 0)

/** 3.2.2: sends or saves what was shared from another app. Every step waits for the result, so a failure is shown and can be tried again. */
class InboxViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as SmartFamilyApp).container
    private val json = Json { ignoreUnknownKeys = true }

    /** done / total while files are going up; null = nothing is running. */
    data class Progress(val done: Int, val total: Int)
    private val _progress = MutableStateFlow<Progress?>(null)
    val progress = _progress.asStateFlow()
    private val _error = MutableStateFlow<Int?>(null)
    val error = _error.asStateFlow()
    fun clearError() { _error.value = null }

    val aiReady get() = c.gemini.isConfigured
    /** What already went up, so trying again after a lost connection does not send it twice. */
    private val sent = HashMap<String, EntryFile>()

    private fun run(onDone: () -> Unit, block: suspend () -> Int?) {
        if (_progress.value != null) return
        _progress.value = Progress(0, 0); _error.value = null
        viewModelScope.launch {
            val problem = try { block() }
                catch (e: SupabaseException) { if (e.code == 413) R.string.chat_too_big else R.string.sh_failed }
                catch (e: java.io.IOException) { R.string.sh_offline }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { R.string.sh_failed }
            _progress.value = null
            if (problem == null) onDone() else _error.value = problem
        }
    }

    private suspend fun upload(familyId: String, target: String, f: SharedFile): EntryFile = sent["$target|${f.id}"] ?: run {
        val bytes = withContext(Dispatchers.IO) { f.file!!.readBytes() }
        val (path, key) = c.chat.uploadMedia(familyId, bytes)
        EntryFile(path, key, f.name, f.mime, f.size).also { sent["$target|${f.id}"] = it }
    }

    private val posted = HashSet<String>()
    fun toChat(chat: ChatEntity, s: Shared, text: String, onDone: () -> Unit) = run(onDone) {
        val now = c.chat.chat(chat.id) ?: chat
        if (!c.chat.hasKey(now)) return@run R.string.chat_waiting_key
        val me = c.settings.current().userId
        s.good.forEachIndexed { i, f ->
            _progress.value = Progress(i, s.good.size)
            if ("${now.id}|${f.id}" !in posted) {
                val up = upload(now.familyId, now.id, f)
                c.chat.send(c.chat.chat(now.id) ?: now, me, MessagePayload(mediaKey = up.key, mediaMime = up.mime, mediaName = up.name), f.chatKind, mediaPath = up.path)
                posted += "${now.id}|${f.id}"
            }
        }
        if (text.isNotBlank()) c.chat.send(c.chat.chat(now.id) ?: now, me, MessagePayload(text = text.trim()), "text")
        ShareInbox.forget(s); null
    }

    // ---------- documents ----------

    /** The files of an entry; null = they cannot be opened on this phone (the family key is missing). */
    suspend fun filesOf(e: HomeEntryEntity): List<EntryFile>? {
        if (e.files.isBlank()) return emptyList()
        val plain = runCatching { c.chat.decryptNote(e.files) }.getOrNull() ?: return null
        return runCatching { json.decodeFromString(ListSerializer(EntryFile.serializer()), plain) }.getOrNull()
    }

    private suspend fun seal(familyId: String, l: List<EntryFile>): String? =
        if (l.isEmpty()) "" else c.chat.encryptForFamily(familyId, json.encodeToString(ListSerializer(EntryFile.serializer()), l))

    /** Adds the files to [e]: a new entry, or one that is already there. */
    fun toDocument(e: HomeEntryEntity, s: Shared, onDone: () -> Unit) = run(onDone) {
        val now = c.db.homeEntrys().get(e.id)
        if (now != null && now.deletedAt != null) return@run R.string.sh_failed
        val before = filesOf(now ?: e) ?: return@run R.string.secret_needs_chat
        // checked before anything goes up: without the family key the files could never be opened
        if (c.chat.encryptForFamily(e.familyId, "x") == null) return@run R.string.secret_needs_chat
        val added = s.good.mapIndexed { i, f -> _progress.value = Progress(i, s.good.size); upload(e.familyId, "docs", f) }
        val latest = c.db.homeEntrys().get(e.id) ?: e
        val sealed = seal(e.familyId, (if (latest.files == (now ?: e).files) before else filesOf(latest) ?: before) + added) ?: return@run R.string.secret_needs_chat
        c.extras.saveHomeEntry(latest.copy(files = sealed))
        ShareInbox.forget(s); null
    }

    fun removeFile(e: HomeEntryEntity, f: EntryFile) = run({}) {
        val now = c.db.homeEntrys().get(e.id) ?: return@run null
        val l = filesOf(now) ?: return@run R.string.secret_needs_chat
        c.extras.saveHomeEntry(now.copy(files = seal(now.familyId, l.filter { it.path != f.path }) ?: return@run R.string.secret_needs_chat)); null
    }

    /** Downloads and decrypts one attached file. Throws when it cannot be brought, so the reason can be shown. */
    suspend fun fetch(f: EntryFile): File {
        val dir = File(getApplication<Application>().cacheDir, "chat").apply { mkdirs() }
        val to = File(dir, f.path.substringAfterLast('/') + "_" + f.name.replace(Regex("[^\\w.\\-]"), "_").takeLast(100))
        if (to.exists()) return to
        val b = c.chat.downloadMedia(f.path, f.key) ?: throw IllegalStateException("cannot be decrypted")
        withContext(Dispatchers.IO) { com.rimon.smartfamily.share.FileStore.writeWhole(to, b) }
        return to
    }

    // ---------- the rest ----------

    suspend fun events(f: SharedFile): List<Ics.Parsed> = withContext(Dispatchers.IO) { runCatching { Ics.parse(f.file!!.readText()) }.getOrDefault(emptyList()) }

    /** Keeps the manual on this phone; false = it could not be saved. */
    fun toAppliance(vm: ApplianceViewModel, a: ApplianceEntity, f: SharedFile, read: Boolean, onDone: () -> Unit) = run(onDone) {
        vm.storeManual(a, Uri.fromFile(f.file!!)).join()
        if (vm.manualSize(a.id) != f.size) return@run R.string.sh_failed
        if (read) vm.parseManualWithAi(a, Uri.fromFile(f.file))
        null
    }

    fun toParcels(text: String, onDone: () -> Unit) = run(onDone) {
        when (com.rimon.smartfamily.parcels.ParcelInbox.process(getApplication(), text, "", "SHARE")) {
            "ignored" -> R.string.pc_share_not_parcel
            "duplicate" -> R.string.sh_parcel_there
            else -> null
        }
    }
}
