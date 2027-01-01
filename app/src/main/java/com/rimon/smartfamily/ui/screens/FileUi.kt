package com.rimon.smartfamily.ui.screens

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.UserManager
import android.provider.Settings
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.rimon.smartfamily.R
import com.rimon.smartfamily.share.FileStore
import com.rimon.smartfamily.sync.SupabaseException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** May this member install and save apps that were sent? Closed until it is known; a child only when the parents opened it. */
val LocalAppInstalls = compositionLocalOf { false }

/** Why a file could not be brought, in words. */
fun fileProblem(e: Throwable): Int = when {
    e is SupabaseException && e.code == 404 -> R.string.fl_gone
    e is SupabaseException && e.code in 400..599 -> R.string.fl_failed
    e is java.io.IOException && e.message?.contains("ENOSPC") == true -> R.string.fl_no_room
    e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.SocketException || e is java.net.SocketTimeoutException || e is javax.net.ssl.SSLException || e is SupabaseException -> R.string.fl_offline
    else -> R.string.fl_failed
}

/** 3.2.3: open, install and save of one received file, with what is happening and what went wrong. */
@Stable
class FileUse(private val context: Context, private val scope: CoroutineScope, val name: String, mime: String, private val load: suspend () -> File) {
    val looksLikeApp = FileStore.looksLikeApp(name, mime)
    val mime = if (name.endsWith(".apk", true)) FileStore.APK_MIME else mime.ifBlank { "application/octet-stream" }
    var allowed = false
    var busy by mutableStateOf(false); private set
    var problem by mutableStateOf<Int?>(null); private set
    /** What "try again" does; null when trying again cannot help. */
    var again by mutableStateOf<(() -> Unit)?>(null); private set
    var saved by mutableStateOf(false); private set
    /** An app that waits for "install from this source" to be allowed. */
    var toAllow by mutableStateOf<File?>(null)
    internal var pick: ManagedActivityResultLauncher<String, Uri?>? = null
    private var picked: File? = null

    private fun fail(r: Int, retry: (() -> Unit)?) { problem = r; again = retry }

    private fun run(retry: () -> Unit, block: suspend (File) -> Unit) {
        if (busy) return
        problem = null; again = null; saved = false
        if (looksLikeApp && !allowed) { fail(R.string.fl_apps_closed, null); return }
        busy = true
        scope.launch {
            try {
                val f = load()
                if (!allowed && withContext(Dispatchers.IO) { FileStore.holdsApp(f) }) fail(R.string.fl_apps_closed, null) else block(f)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { fail(fileProblem(e), retry) } finally { busy = false }
        }
    }

    fun open(): Unit = run(::open) { f -> if (withContext(Dispatchers.IO) { FileStore.isApk(f) }) install(f) else if (!view(f, mime)) fail(R.string.fl_no_app, null) }

    fun save(): Unit = run(::save) { f ->
        if (Build.VERSION.SDK_INT >= 29) { withContext(Dispatchers.IO) { FileStore.toDownloads(context, f, FileStore.nameFor(name, mime), mime) }; saved = true }
        else { picked = f; pick?.launch(FileStore.nameFor(name, mime)) }
    }

    /** Before Android 10 the phone asks where to save. */
    internal fun onPicked(to: Uri?) {
        val f = picked ?: return; picked = null; if (to == null) return
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(to)!!.use { o -> f.inputStream().use { it.copyTo(o) } } } }
                .onSuccess { saved = true }.onFailure { if (it is CancellationException) throw it; fail(fileProblem(it), ::save) }
        }
    }

    fun install(f: File) {
        val um = context.getSystemService(UserManager::class.java)
        when {
            um?.hasUserRestriction(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES) == true || um?.hasUserRestriction(UserManager.DISALLOW_INSTALL_APPS) == true ||
                (Build.VERSION.SDK_INT >= 29 && um?.hasUserRestriction(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY) == true) -> fail(R.string.fl_device_blocks, null)
            !context.packageManager.canRequestPackageInstalls() -> toAllow = f
            else -> { val i = intent(f, FileStore.APK_MIME); try { context.startActivity(i) } catch (e: ActivityNotFoundException) { fail(R.string.fl_no_app, null) } }
        }
    }

    internal fun allowedNow() { val f = toAllow ?: return; toAllow = null; if (context.packageManager.canRequestPackageInstalls()) install(f) else fail(R.string.fl_not_allowed, { install(f) }) }

    private fun intent(f: File, type: String): Intent {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", f)
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK).apply { clipData = ClipData.newRawUri("", uri) }
    }
    /** false = no app on this device opens this kind of file. */
    private fun view(f: File, type: String): Boolean {
        val i = intent(f, type)
        if (context.packageManager.queryIntentActivities(i, 0).isEmpty()) return false
        return runCatching { context.startActivity(Intent.createChooser(i, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)) }.isSuccess
    }
}

@Composable
fun rememberFileUse(key: Any, name: String, mime: String, load: suspend () -> File): FileUse {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val now by rememberUpdatedState(load)
    val use = remember(key) { FileUse(context, scope, name, mime) { now() } }
    use.allowed = LocalAppInstalls.current
    if (Build.VERSION.SDK_INT < 29) use.pick = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { use.onPicked(it) }
    return use
}

/** What is happening with the file, under it. */
@Composable
fun FileStatus(use: FileUse) {
    if (use.busy) Row(Modifier.padding(4.dp).testTag("file_busy"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Text(stringResource(R.string.fl_busy), style = MaterialTheme.typography.bodySmall)
    }
    if (use.saved) Text("✓ " + stringResource(if (Build.VERSION.SDK_INT >= 29) R.string.fl_saved else R.string.fl_saved_there), Modifier.padding(4.dp).testTag("file_saved"), style = MaterialTheme.typography.bodySmall)
    use.problem?.let { p ->
        Text(stringResource(p), Modifier.padding(4.dp).testTag("file_problem"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        use.again?.let { a -> TextButton(onClick = a, modifier = Modifier.testTag("file_again")) { Text(stringResource(R.string.fl_again)) } }
    }
    if (use.toAllow != null) {
        val context = LocalContext.current
        val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { use.allowedNow() }
        AlertDialog(onDismissRequest = { use.toAllow = null }, modifier = Modifier.testTag("file_allow"), title = { Text(stringResource(R.string.fl_allow)) }, text = { Text(stringResource(R.string.fl_allow_text)) },
            confirmButton = { TextButton(onClick = {
                val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
                runCatching { settings.launch(i) }.onFailure { runCatching { settings.launch(Intent(Settings.ACTION_SECURITY_SETTINGS)) } }
            }) { Text(stringResource(R.string.fl_allow_go)) } },
            dismissButton = { TextButton(onClick = { use.toAllow = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

/** "Open" (or "Install") and "Save to the device". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FileButtons(use: FileUse) = FlowRow {
    TextButton(onClick = use::open, enabled = !use.busy, modifier = Modifier.testTag("file_open")) { Text(stringResource(if (use.looksLikeApp) R.string.fl_install else R.string.chat_open_file)) }
    TextButton(onClick = use::save, enabled = !use.busy, modifier = Modifier.testTag("file_save")) { Text(stringResource(R.string.fl_save)) }
}

@Composable
fun SaveIcon(use: FileUse) = IconButton(onClick = use::save, enabled = !use.busy, modifier = Modifier.testTag("file_save")) { Icon(Icons.Outlined.Download, stringResource(R.string.fl_save)) }
