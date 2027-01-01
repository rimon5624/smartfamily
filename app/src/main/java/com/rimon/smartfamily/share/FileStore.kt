package com.rimon.smartfamily.share

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File
import java.io.IOException

/** 3.2.3: a received file on its way out of the app: what it is, and saving it on the device. */
object FileStore {
    const val APK_MIME = "application/vnd.android.package-archive"
    const val FOLDER = "SmartFamily"
    private val PACKAGES = setOf("apk", "apks", "apkm", "xapk", "aab")

    /** By its name and type, before it is downloaded. */
    fun looksLikeApp(name: String, mime: String) = mime == APK_MIME || name.substringAfterLast('.', "").lowercase() in PACKAGES

    /** By what is inside, whatever it is called: renaming an app to ".zip" or ".jpg" does not make it something else. */
    fun isApk(f: File): Boolean = runCatching {
        f.inputStream().use { i -> i.read() == 'P'.code && i.read() == 'K'.code } && java.util.zip.ZipFile(f).use { z ->
            z.getEntry("AndroidManifest.xml") != null
        }
    }.getOrDefault(false)
    fun holdsApp(f: File): Boolean = isApk(f) || runCatching {
        f.inputStream().use { i -> i.read() == 'P'.code && i.read() == 'K'.code } && java.util.zip.ZipFile(f).use { z -> z.entries().asSequence().any { it.name.substringAfterLast('.').lowercase() in PACKAGES } }
    }.getOrDefault(false)

    /** A name that says what the file is, also when none came with it. */
    fun nameFor(name: String, mime: String, now: Long = System.currentTimeMillis()): String {
        val clean = if (name.isBlank()) "" else ShareInbox.cleanName(name)
        if (clean.isNotEmpty() && '.' in clean) return clean
        val ext = if (mime == APK_MIME) "apk" else MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
        val base = clean.ifEmpty { "SmartFamily-" + java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date(now)) }
        return if (ext == null) base else "$base.$ext"
    }

    /** Copies the file to Downloads/SmartFamily (Android 10 and up; no permission is needed). */
    fun toDownloads(c: Context, f: File, name: String, mime: String): Uri {
        check(Build.VERSION.SDK_INT >= 29)
        val cr = c.contentResolver
        val v = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER); put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: throw IOException("no place in Downloads")
        try {
            (cr.openOutputStream(uri) ?: throw IOException("cannot write")).use { out -> f.inputStream().use { it.copyTo(out) } }
            cr.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) { runCatching { cr.delete(uri, null, null) }; throw e }
        return uri
    }

    /** Writes the whole file or nothing: a download that was cut must not look like a finished one next time. */
    fun writeWhole(to: File, bytes: ByteArray) {
        val part = File.createTempFile("part", null, to.parentFile)
        try { part.writeBytes(bytes); if (!part.renameTo(to)) throw IOException("cannot keep the file") } finally { part.delete() }
    }
}
