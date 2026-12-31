package com.rimon.smartfamily.share

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.IntentCompat
import com.rimon.smartfamily.MainActivity
import com.rimon.smartfamily.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** One file that was shared with the app: a private copy ([file]), or why it cannot be used ([problem]). */
data class SharedFile(val id: String, val name: String, val mime: String, val size: Long, val file: File?, val problem: Int? = null) {
    val isImage get() = mime.startsWith("image/")
    val isVideo get() = mime.startsWith("video/")
    val isPdf get() = mime == "application/pdf"
    val isIcs get() = mime == "text/calendar" || name.endsWith(".ics", true)
    /** The kind of chat message it becomes. */
    val chatKind get() = if (isImage) "image" else if (isVideo) "video" else "file"
}

data class Shared(val id: String, val text: String, val files: List<SharedFile>, val loading: Boolean, /** more files than can be taken at once */ val left: Int = 0) {
    val good get() = files.filter { it.problem == null && it.file != null }
}

/** 3.2.2: what another app shared, waiting for the user to choose where it goes. Nothing is saved or sent before that. */
object ShareInbox {
    const val MAX_BYTES = 20 * 1024 * 1024
    const val MAX_FILES = 20
    val state = MutableStateFlow<Shared?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun open(c: Context, uris: List<Uri>, text: String) {
        val app = c.applicationContext
        val id = java.util.UUID.randomUUID().toString()
        state.value = Shared(id, text, emptyList(), loading = true)
        scope.launch {
            val root = File(app.cacheDir, "shared")
            // copies from earlier shares (kept for a while, as reading a receipt continues after the screen closes)
            root.listFiles()?.filter { it.name != id && it.lastModified() < System.currentTimeMillis() - 3_600_000L }?.forEach { it.deleteRecursively() }
            val dir = File(root, id).apply { mkdirs() }
            val files = uris.take(MAX_FILES).mapIndexed { i, u -> copy(app, u, File(dir, "$i"), "$id-$i") }
            state.compareAndSet(state.value?.takeIf { it.id == id } ?: return@launch, Shared(id, text, files, loading = false, left = (uris.size - MAX_FILES).coerceAtLeast(0)))
        }
    }

    fun close() { state.value = null }

    /** The files were sent: the copies are not needed any more. */
    fun forget(s: Shared) { s.files.forEach { it.file?.delete() } }

    private fun copy(c: Context, uri: Uri, to: File, id: String): SharedFile {
        val cr = c.contentResolver
        var name = ""
        runCatching { cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) name = it.getString(0).orEmpty() } }
        name = cleanName(name.ifBlank { uri.lastPathSegment.orEmpty() })
        val mime = mimeOf(runCatching { cr.getType(uri) }.getOrNull(), name)
        // never our own private files, and never a bare path: another app could point at something it may not read itself
        if (uri.scheme != "content" || uri.authority.orEmpty().substringAfter('@').startsWith(c.packageName)) return SharedFile(id, name, mime, 0, null, R.string.sh_unreadable)
        return try {
            var size = 0L
            cr.openInputStream(uri)!!.use { input -> to.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) { val n = input.read(buf); if (n < 0) break; size += n; if (size > MAX_BYTES) break; out.write(buf, 0, n) }
            } }
            when {
                size > MAX_BYTES -> { to.delete(); SharedFile(id, name, mime, size, null, R.string.chat_too_big) }
                size == 0L -> { to.delete(); SharedFile(id, name, mime, 0, null, R.string.sh_empty) }
                else -> SharedFile(id, name, mime, size, to)
            }
        } catch (e: Exception) { to.delete(); SharedFile(id, name, mime, 0, null, R.string.sh_unreadable) }
    }

    fun cleanName(s: String) = s.substringAfterLast('/').filter { !it.isISOControl() && it !in "\\:*?\"<>|" }.trim().takeLast(120).ifBlank { "file" }

    /** What the other app says, unless it says nothing useful; then by the end of the name. */
    fun mimeOf(said: String?, name: String): String {
        val s = said?.lowercase()?.substringBefore(';')?.trim().orEmpty()
        if (s.isNotEmpty() && '*' !in s && s != "application/octet-stream") return s
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext == "ics") return "text/calendar"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }
}

/** "Share → SmartFamily" from any app. It only hands the content over; the app's own screen asks where it should go. */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) take()
        finish()
    }

    private fun take() {
        val i = intent ?: return
        val uris = when (i.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java).orEmpty().filterNotNull()
            else -> return
        }.distinct()
        val body = i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty().trim()
        val subject = i.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty().trim()
        val text = (if (uris.isEmpty() && subject.isNotEmpty() && !body.contains(subject)) "$subject\n$body" else body).trim().take(4000)
        val open = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (uris.isNotEmpty()) runCatching {
            // the permission to read the files lives as long as the screen that holds it, and this one closes now
            open.clipData = ClipData.newRawUri("", uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
            open.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (uris.isNotEmpty() || text.isNotEmpty()) ShareInbox.open(this, uris, text)
        runCatching { startActivity(open) }.onFailure { open.clipData = null; open.removeFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); startActivity(open) }
    }
}
