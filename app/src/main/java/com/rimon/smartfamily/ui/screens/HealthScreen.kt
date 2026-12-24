package com.rimon.smartfamily.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.rimon.smartfamily.CrashLog
import com.rimon.smartfamily.R
import com.rimon.smartfamily.SmartFamilyApp
import com.rimon.smartfamily.backup.AutoBackupWorker
import com.rimon.smartfamily.parcels.ParcelInbox
import com.rimon.smartfamily.parcels.ParcelNotificationListener
import com.rimon.smartfamily.parcels.ParcelSmsScan
import com.rimon.smartfamily.smart.ChatNotifier
import com.rimon.smartfamily.sync.Push
import com.rimon.smartfamily.ui.components.SfTopAppBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** null = not known / not relevant (grey), true = fine (green), false = needs attention (red). */
private data class HealthRow(val title: String, val detail: String, val ok: Boolean?, val action: String? = null, val onAction: (() -> Unit)? = null)

/** 2.5: one place that says whether everything works — sync, live chat, notifications, parcels, backup, server security. */
object Health {
    /** Server security self-check (schema facts only). Empty list = all fine; null = could not check. */
    suspend fun securityIssues(c: Context): List<Pair<String, String>>? = runCatching {
        val k = (c.applicationContext as SmartFamilyApp).container
        if (!k.api.isSignedIn) return null
        val text = k.api.rpc("sf_security_report", kotlinx.serialization.json.buildJsonObject { })
        (kotlinx.serialization.json.Json.parseToJsonElement(text) as kotlinx.serialization.json.JsonArray).map { e ->
            val o = e as kotlinx.serialization.json.JsonObject
            fun s(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
            s("kind") to s("name")
        }
    }.getOrNull()

    fun agoText(c: Context, t: Long): String {
        if (t <= 0) return c.getString(R.string.hl_never)
        val m = (System.currentTimeMillis() - t) / 60_000
        return when {
            m < 1 -> c.getString(R.string.hl_just_now)
            m < 60 -> c.getString(R.string.hl_min_ago, m.toInt())
            m < 48 * 60 -> c.getString(R.string.hl_hours_ago, (m / 60).toInt())
            else -> c.getString(R.string.hl_days_ago, (m / 1440).toInt())
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HealthScreen(isAdmin: Boolean, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val k = remember { (context.applicationContext as SmartFamilyApp).container }
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    val life = LocalLifecycleOwner.current
    LaunchedEffect(Unit) { life.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { tick++; delay(5_000) } } }
    var settings by remember { mutableStateOf<com.rimon.smartfamily.data.prefs.AppSettings?>(null) }
    var pending by remember { mutableIntStateOf(-1) }
    var security by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var securityChecked by remember { mutableStateOf(false) }
    var syncing by remember { mutableStateOf(false) }
    var smsFound by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var crashSend by remember { mutableStateOf(CrashLog.sendEnabled(context)) }
    LaunchedEffect(tick) {
        settings = k.settings.current()
        pending = withContext(Dispatchers.IO) { k.sync.pendingCount() }
    }
    LaunchedEffect(isAdmin) { if (isAdmin) { security = Health.securityIssues(context); securityChecked = true } }

    fun open(action: String) = runCatching { context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    fun appDetails() = runCatching {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    val s = settings
    val rows = mutableListOf<Pair<String, List<HealthRow>>>()
    if (s != null && tick >= 0) {
        // ---- sync ----
        val signedIn = s.supabaseConfigured && k.api.isSignedIn
        val syncOk = signedIn && s.lastSyncError.isBlank() && System.currentTimeMillis() - s.lastSyncAt < 6 * 3_600_000L
        rows += stringResource(R.string.hl_sec_sync) to listOf(
            HealthRow(stringResource(R.string.hl_sync), when {
                !signedIn -> stringResource(R.string.hl_not_signed_in)
                s.lastSyncError.isNotBlank() -> stringResource(R.string.hl_sync_error, Health.agoText(context, s.lastSyncAt), s.lastSyncError.take(120))
                else -> stringResource(R.string.hl_sync_ok, Health.agoText(context, s.lastSyncAt))
            }, if (!signedIn) false else syncOk, stringResource(if (signedIn) R.string.hl_sync_now else R.string.hl_open)) {
                if (!signedIn) onOpen("cloud") else { syncing = true; scope.launch { k.sync.syncNow(); syncing = false; tick++ } }
            },
            HealthRow(stringResource(R.string.hl_pending), if (pending <= 0) stringResource(R.string.hl_pending_none) else stringResource(R.string.hl_pending_n, pending),
                if (pending < 0) null else pending == 0 || System.currentTimeMillis() - s.lastSyncAt < 120_000L),
            HealthRow(stringResource(R.string.ns_dialog), k.rejected.rows.value.size.let { if (it == 0) stringResource(R.string.ns_none) else stringResource(R.string.ns_title, it) },
                k.rejected.rows.value.isEmpty(), if (k.rejected.rows.value.isEmpty()) null else stringResource(R.string.hl_open)) { onOpen("today") },
            HealthRow(stringResource(R.string.hl_live), if (k.realtime.connectedSince > 0) stringResource(R.string.hl_live_on, Health.agoText(context, k.realtime.connectedSince)) else stringResource(R.string.hl_live_off),
                if (!signedIn) null else k.realtime.connectedSince > 0),
        )
        // ---- notifications ----
        val granted = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val battery = pm.isIgnoringBatteryOptimizations(context.packageName)
        val pushOk = granted && !ChatNotifier.channelBlocked(context) && Push.available(context) && Push.registered(context)
        rows += stringResource(R.string.hl_sec_notify) to listOf(
            HealthRow(stringResource(R.string.hl_push), stringResource(if (pushOk) R.string.hl_push_ok else R.string.hl_push_bad), pushOk, stringResource(R.string.hl_check)) { onOpen("notify_check") },
            HealthRow(stringResource(R.string.hl_battery), stringResource(if (battery) R.string.hl_battery_ok else R.string.hl_battery_bad), battery,
                if (battery) null else stringResource(R.string.hl_fix)) { open(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).onFailure { appDetails() } },
        )
        // ---- parcels ----
        val smsOn = ParcelInbox.smsOn(context)
        val sms = ParcelSmsScan.canRead(context)
        val listen = ParcelNotificationListener.enabled(context)
        rows += stringResource(R.string.hl_sec_parcels) to listOf(
            HealthRow(stringResource(R.string.hl_sms), stringResource(when { !smsOn -> R.string.hl_off_by_choice; sms -> R.string.hl_allowed; else -> R.string.hl_not_allowed }),
                if (!smsOn) null else sms, if (smsOn && !sms) stringResource(R.string.hl_fix) else null) { onOpen("parcels_setup") },
            // 3.1: is anything read at all, and a check on demand
            HealthRow(stringResource(R.string.sm_title), com.rimon.smartfamily.parcels.SmsCatchUp.let { x ->
                    (if (x.lastLive(context) > 0) stringResource(R.string.sm_last, Health.agoText(context, x.lastLive(context))) else stringResource(R.string.sm_never)) +
                        (if (x.missed(context) > 0) " " + stringResource(R.string.sm_missed, x.missed(context)) else "") + (smsFound?.let { "\n" + stringResource(R.string.sm_found, it.first, it.second) } ?: "") },
                if (!smsOn && !com.rimon.smartfamily.smart.CardSpend.enabled(context)) null else sms, if (sms && smsOn) stringResource(R.string.sm_check) else null) {
                scope.launch { smsFound = withContext(Dispatchers.IO) { com.rimon.smartfamily.parcels.SmsCatchUp.run(context, force = true); ParcelSmsScan.scan(context, 14) }; tick++ }
            },
            HealthRow(stringResource(R.string.hl_listener), stringResource(if (listen) R.string.hl_allowed else R.string.hl_not_allowed), if (ParcelInbox.appsOn(context).isNotEmpty()) listen else null,
                if (ParcelInbox.appsOn(context).isNotEmpty() && !listen) stringResource(R.string.hl_fix) else null) { onOpen("parcels_setup") },
        )
        // ---- backup & crashes ----
        val lastBackup = AutoBackupWorker.last(context)
        rows += stringResource(R.string.hl_sec_backup) to listOf(
            HealthRow(stringResource(R.string.hl_backup), if (lastBackup > 0) stringResource(R.string.hl_backup_last, Health.agoText(context, lastBackup)) else stringResource(R.string.hl_backup_none),
                if (lastBackup <= 0) null else System.currentTimeMillis() - lastBackup < 9 * 86_400_000L, stringResource(R.string.hl_open)) { onOpen("backup") },
            HealthRow(stringResource(R.string.hl_crash), CrashLog.lastAt(context).let { if (it > 0) stringResource(R.string.hl_crash_last, Health.agoText(context, it)) else stringResource(R.string.hl_crash_none) },
                CrashLog.lastAt(context).let { it <= 0 || System.currentTimeMillis() - it > 7 * 86_400_000L }),
        )
        // ---- server security (admins) ----
        if (isAdmin) rows += stringResource(R.string.hl_sec_security) to listOf(
            HealthRow(stringResource(R.string.hl_security), when {
                !securityChecked -> stringResource(R.string.hl_checking)
                security == null -> stringResource(R.string.hl_security_unknown)
                security!!.isEmpty() -> stringResource(R.string.hl_security_ok)
                else -> stringResource(R.string.hl_security_bad, security!!.size) + "\n" + security!!.take(6).joinToString("\n") { "• " + it.second + " (" + it.first + ")" }
            }, if (!securityChecked || security == null) null else security!!.isEmpty(), stringResource(R.string.hl_check_again)) {
                securityChecked = false; scope.launch { security = Health.securityIssues(context); securityChecked = true }
            },
        )
    }

    Scaffold(contentWindowInsets = com.rimon.smartfamily.ui.components.screenInsets(), topBar = {
        SfTopAppBar(title = { Text(stringResource(R.string.hl_title)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) } },
            actions = { IconButton(onClick = { tick++ }) { Icon(Icons.Outlined.Refresh, stringResource(R.string.hl_refresh)) } })
    }) { inner ->
        Column(Modifier.padding(top = inner.calculateTopPadding()).verticalScroll(rememberScrollState()).padding(16.dp).testTag("health_screen"),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val all = rows.flatMap { it.second }
            val bad = all.count { it.ok == false }
            Row(Modifier.fillMaxWidth().background(if (bad == 0) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(16.dp)).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(if (bad == 0) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline, null, Modifier.size(32.dp))
                Spacer(Modifier.width(12.dp))
                Text(if (bad == 0) stringResource(R.string.hl_all_ok) else stringResource(R.string.hl_n_bad, bad), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            if (syncing) Text(stringResource(R.string.hl_syncing), style = MaterialTheme.typography.bodySmall)
            rows.forEach { (title, list) ->
                Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                list.forEach { r -> HealthRowView(r) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.hl_crash_send), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.hl_crash_send_sub), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(crashSend, { crashSend = it; CrashLog.setSendEnabled(context, it) })
            }
        }
    }
}

@Composable
private fun HealthRowView(r: HealthRow) {
    val (icon, tint) = when (r.ok) {
        true -> Icons.Outlined.CheckCircle to MaterialTheme.colorScheme.tertiary
        false -> Icons.Outlined.ErrorOutline to MaterialTheme.colorScheme.error
        null -> Icons.Outlined.HelpOutline to MaterialTheme.colorScheme.outline
    }
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(14.dp))
        .then(if (r.onAction != null && r.action != null) Modifier.clickable { r.onAction.invoke() } else Modifier).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(24.dp), tint = tint)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(r.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(r.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (r.action != null && r.onAction != null) OutlinedButton(onClick = r.onAction) { Text(r.action, maxLines = 2) }
    }
}
