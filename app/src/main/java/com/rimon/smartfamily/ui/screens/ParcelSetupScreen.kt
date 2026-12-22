@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.rimon.smartfamily.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.rimon.smartfamily.R
import com.rimon.smartfamily.parcels.ParcelInbox
import com.rimon.smartfamily.parcels.ParcelNearby
import com.rimon.smartfamily.parcels.ParcelNotificationListener
import com.rimon.smartfamily.parcels.ParcelSmsScan
import com.rimon.smartfamily.ui.ParcelsViewModel
import com.rimon.smartfamily.ui.components.CopyValue
import com.rimon.smartfamily.ui.components.GuideStep
import com.rimon.smartfamily.ui.components.OpenSiteButton
import com.rimon.smartfamily.ui.components.SfTopAppBar
import com.rimon.smartfamily.ui.components.TestResult
import kotlinx.coroutines.launch

/** 2.3 parcels setup: SMS, WhatsApp / e-mail notifications, link safety, "you are near", a first scan. Each step can be skipped. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ParcelSetupScreen(vm: ParcelsViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val life = LocalLifecycleOwner.current
    LaunchedEffect(Unit) { life.repeatOnLifecycle(Lifecycle.State.RESUMED) { tick++ } }
    val smsPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) { ParcelInbox.setSmsOn(context, true); vm.scanSms() }; tick++
    }
    val bgPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val finePerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok && Build.VERSION.SDK_INT >= 29) bgPerm.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION); tick++
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val scan by vm.scan.collectAsState()
    val sb by vm.sbTest.collectAsState()
    var sbKey by remember { mutableStateOf("") }
    var hasKey by remember { mutableStateOf(!ParcelInbox.safeBrowsingKey(context).isNullOrBlank()) }
    var apps by remember { mutableStateOf(ParcelInbox.appsOn(context)) }
    var nearby by remember { mutableStateOf(ParcelInbox.nearbyOn(context)) }
    val smsGranted = tick >= 0 && ParcelSmsScan.canReceive(context) && ParcelSmsScan.canRead(context)
    val smsOn = tick >= 0 && ParcelInbox.smsOn(context) && smsGranted
    val listenerOn = tick >= 0 && ParcelNotificationListener.enabled(context)
    val nearOk = tick >= 0 && ParcelNearby.hasPermissions(context)
    fun appInfo() = runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

    Scaffold(contentWindowInsets = com.rimon.smartfamily.ui.components.screenInsets(), topBar = {
        SfTopAppBar(title = { Text(stringResource(R.string.pc_setup_title)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) } })
    }) { inner ->
        Column(Modifier.padding(top = inner.calculateTopPadding()).verticalScroll(rememberScrollState()).padding(16.dp).testTag("pc_setup_screen"),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.pc_s_intro), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.pc_s_privacy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            GuideStep(1, stringResource(R.string.pc_s1), stringResource(R.string.pc_s1_body), done = smsOn) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.pc_s1_switch), Modifier.weight(1f))
                    Switch(checked = smsOn, onCheckedChange = { on ->
                        if (!on) { ParcelInbox.setSmsOn(context, false); tick++ }
                        else if (smsGranted) { ParcelInbox.setSmsOn(context, true); vm.scanSms(); tick++ }
                        else smsPerm.launch(arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS))
                    }, modifier = Modifier.testTag("pc_sms_switch"))
                }
                if (!smsGranted) {
                    Text(stringResource(R.string.pc_s_restricted), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { appInfo() }) { Text(stringResource(R.string.pc_s_open_app_info)) }
                }
                scan?.let { (a, r) -> TestResult(if (a < 0) null else true, if (a < 0) stringResource(R.string.pc_s_scanning) else stringResource(R.string.pc_s_scanned, a, r)) }
            }

            GuideStep(2, stringResource(R.string.pc_s2), stringResource(R.string.pc_s2_body), done = listenerOn) {
                TestResult(listenerOn, stringResource(if (listenerOn) R.string.nc_ok else R.string.pc_s2_off))
                OutlinedButton(onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }) { Text(stringResource(if (listenerOn) R.string.pc_s2_manage else R.string.pc_s2_allow)) }
                if (!listenerOn) {
                    Text(stringResource(R.string.pc_s_restricted), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { appInfo() }) { Text(stringResource(R.string.pc_s_open_app_info)) }
                }
                Text(stringResource(R.string.pc_s2_apps), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ParcelInbox.APP_NAMES.forEach { (pkg, name) ->
                        FilterChip(selected = pkg in apps, onClick = {
                            apps = if (pkg in apps) apps - pkg else apps + pkg; ParcelInbox.setAppsOn(context, apps)
                        }, label = { Text(name) })
                    }
                }
                Text(stringResource(R.string.pc_s2_limits), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            GuideStep(3, stringResource(R.string.pc_s3), stringResource(R.string.pc_s3_body), done = hasKey) {
                Text(stringResource(R.string.pc_s3_without), style = MaterialTheme.typography.bodySmall)
                // 2.3.1: the full path — enabling the API alone does not show a key
                Text(stringResource(R.string.pc_s3_a), style = MaterialTheme.typography.bodySmall)
                OpenSiteButton(stringResource(R.string.pc_s3_console), "https://console.cloud.google.com/apis/library/safebrowsing.googleapis.com")
                Text(stringResource(R.string.pc_s3_b), style = MaterialTheme.typography.bodySmall)
                OpenSiteButton(stringResource(R.string.pc_s3_credentials), "https://console.cloud.google.com/apis/credentials")
                Text(stringResource(R.string.pc_s3_c), style = MaterialTheme.typography.bodySmall)
                CopyValue("API restrictions", "Safe Browsing API")
                OutlinedTextField(sbKey, { sbKey = it.trim() }, label = { Text(stringResource(R.string.pc_s3_key)) }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(enabled = sbKey.isNotBlank(), onClick = { vm.testSafeBrowsing(sbKey) }) { Text(stringResource(R.string.ai_test)) }
                    Button(enabled = sb == "ok", onClick = { ParcelInbox.setSafeBrowsingKey(context, sbKey); sbKey = ""; hasKey = true }) { Text(stringResource(R.string.save)) }
                    if (hasKey) TextButton(onClick = { ParcelInbox.setSafeBrowsingKey(context, null); hasKey = false }) { Text(stringResource(R.string.ai_remove)) }
                }
                sb?.let { r ->
                    val err = r.removePrefix("error:")
                    TestResult(if (r == "…") null else r == "ok", when {
                        r == "…" -> stringResource(R.string.nc_sending)
                        r == "ok" -> stringResource(R.string.pc_s3_ok)
                        r == "nomatch" -> stringResource(R.string.pc_s3_nomatch)
                        err == "badkey" -> stringResource(R.string.pc_s3_e_badkey)
                        err == "disabled" -> stringResource(R.string.pc_s3_e_disabled)
                        err == "restricted" -> stringResource(R.string.pc_s3_e_restricted)
                        err == "quota" -> stringResource(R.string.pc_s3_e_quota)
                        err == "offline" -> stringResource(R.string.ai_check_offline)
                        else -> stringResource(R.string.pc_s3_error) + if (err.isNotBlank()) " ($err)" else ""
                    })
                }
                Text(stringResource(R.string.pc_sb_notice), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val trusted = remember(tick) { ParcelInbox.trusted(context) }
                if (trusted.isNotEmpty()) {
                    Text(stringResource(R.string.pc_s3_trusted), style = MaterialTheme.typography.labelLarge)
                    trusted.forEach { h -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(h, Modifier.weight(1f)); TextButton(onClick = { ParcelInbox.untrust(context, h); tick++ }) { Text(stringResource(R.string.delete)) }
                    } }
                }
            }

            GuideStep(4, stringResource(R.string.pc_s4), stringResource(R.string.pc_s4_body), done = nearby && nearOk) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.pc_s4_switch), Modifier.weight(1f))
                    Switch(checked = nearby, onCheckedChange = { on ->
                        nearby = on; ParcelInbox.setNearbyOn(context, on)
                        if (on && !nearOk) finePerm.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                        scope.launch { ParcelNearby.refresh(context) }
                    })
                }
                if (nearby && !nearOk) Text(stringResource(R.string.pc_s4_always), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            GuideStep(5, stringResource(R.string.pc_s_rem), stringResource(R.string.pc_s_rem_body), done = false) { ParcelReminderSettings() }

            GuideStep(6, stringResource(R.string.pc_s5), stringResource(R.string.pc_s5_body), done = false) {}
            Spacer(Modifier.height(24.dp))
        }
    }
}
