package com.rimon.smartfamily.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.TabletAndroid
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.rimon.smartfamily.R
import com.rimon.smartfamily.data.db.KidProfileEntity
import com.rimon.smartfamily.data.db.MemberEntity
import com.rimon.smartfamily.model.AppModule
import com.rimon.smartfamily.model.KidAccess
import com.rimon.smartfamily.model.KidTab
import com.rimon.smartfamily.model.Role
import com.rimon.smartfamily.sync.ChildDevice
import com.rimon.smartfamily.sync.DeviceCode
import com.rimon.smartfamily.ui.AppViewModel
import com.rimon.smartfamily.ui.JoinViewModel
import com.rimon.smartfamily.ui.components.AlertDialog
import com.rimon.smartfamily.ui.components.InfoRow
import com.rimon.smartfamily.ui.components.SectionTitle
import com.rimon.smartfamily.ui.components.SfTopAppBar
import com.rimon.smartfamily.ui.components.screenInsets
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

/** One line that says whether the child's device is connected and when it was last heard from. */
@Composable
fun deviceStatus(d: ChildDevice?): String = when {
    d == null -> stringResource(R.string.kp_status_unknown)
    !d.managed -> stringResource(R.string.kp_status_email)
    d.devices == 0 -> stringResource(R.string.kp_status_none)
    else -> stringResource(R.string.kp_status_on, d.devices) + (d.lastSeen?.let { " · " + stringResource(R.string.kp_seen, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it))) } ?: "")
}

/** The two things a parent does with a child, on the child's row in the family screen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChildActions(m: MemberEntity, vm: AppViewModel, onControl: () -> Unit) {
    val devices by vm.childDevices.collectAsState()
    var connect by remember { mutableStateOf(false) }
    val d = devices[m.id]
    Column(Modifier.fillMaxWidth().padding(start = 52.dp, bottom = 8.dp)) {
        if (vm.isSignedIn) Text(deviceStatus(d), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onControl, modifier = Modifier.testTag("kid_control")) { Icon(Icons.Outlined.Tune, null, Modifier.size(18.dp)); Text(" " + stringResource(R.string.kp_what_open)) }
            if (d?.managed != false) OutlinedButton(onClick = { connect = true }, modifier = Modifier.testTag("kid_connect")) { Icon(Icons.Outlined.TabletAndroid, null, Modifier.size(18.dp)); Text(" " + stringResource(R.string.kp_connect)) }
        }
    }
    if (connect) ConnectDeviceDialog(m, vm) { connect = false }
}

/** The one-time code for the child's device, and what happens with it, live. */
@Composable
fun ConnectDeviceDialog(m: MemberEntity, vm: AppViewModel, onDismiss: () -> Unit) {
    var code by remember { mutableStateOf<DeviceCode?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var connected by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val devices by vm.childDevices.collectAsState()
    LaunchedEffect(attempt) {
        code = null; connected = false
        if (!vm.isSignedIn) return@LaunchedEffect
        vm.loadChildDevices(m.familyId)
        val before = vm.childDevices.value[m.id]?.devices ?: 0
        val c = vm.deviceCode(m.id); code = c
        if (c.error.isNotEmpty() || c.code.isEmpty()) return@LaunchedEffect
        while (!connected && System.currentTimeMillis() < c.expiresAt) {
            repeat(3) { delay(1000); now = System.currentTimeMillis() }
            vm.loadChildDevices(m.familyId)
            if ((vm.childDevices.value[m.id]?.devices ?: 0) > before) { connected = true; vm.childConnected() }
        }
        now = System.currentTimeMillis()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.kp_connect_title, m.displayName)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val c = code
                val left = ((c?.expiresAt ?: 0L) - now) / 1000
                when {
                    !vm.isSignedIn -> Text(stringResource(R.string.family_needs_cloud))
                    connected -> {
                        Icon(Icons.Outlined.CheckCircle, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.secondary)
                        Text(stringResource(R.string.kp_connected, m.displayName), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                    }
                    c == null -> { CircularProgressIndicator(); Text(stringResource(R.string.kp_making_code)) }
                    c.code.isEmpty() -> {
                        Text(stringResource(when (c.error) { "offline" -> R.string.jn_err_offline; "has_account" -> R.string.jn_err_has_account; "not_child" -> R.string.jn_err_not_child
                            "not_allowed" -> R.string.kp_err_admin; else -> R.string.jn_err_server }), color = MaterialTheme.colorScheme.error)
                        Button(onClick = { attempt++ }) { Text(stringResource(R.string.jn_retry)) }
                    }
                    left <= 0 -> { Text(stringResource(R.string.kp_code_old)); Button(onClick = { attempt++ }) { Text(stringResource(R.string.kp_new_code)) } }
                    else -> {
                        Text(stringResource(R.string.kp_connect_how), style = MaterialTheme.typography.bodyMedium)
                        QrImage(JoinViewModel.CHILD_QR + c.code)
                        Text(c.code.chunked(4).joinToString("-"), style = MaterialTheme.typography.headlineMedium, fontFamily = FontFamily.Monospace, modifier = Modifier.testTag("kid_code"))
                        Text(stringResource(R.string.kp_code_left, "%d:%02d".format(left / 60, left % 60)), style = MaterialTheme.typography.bodySmall)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Text(stringResource(R.string.kp_waiting_scan))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(if (connected) R.string.ok else R.string.close)) } },
    )
}

/** "What is open for…" — everything a parent decides for one child, from the parent's own phone. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun KidControlScreen(vm: AppViewModel, familyId: String, memberId: String, onBack: () -> Unit) {
    val members by remember(familyId) { vm.members(familyId) }.collectAsState(initial = emptyList())
    val settings by vm.settings.collectAsState()
    val m = members.firstOrNull { it.id == memberId }
    val parent = members.firstOrNull { it.userId == settings?.userId }?.let { Role.parse(it.role).canManage } == true
    val stored by remember(memberId) { vm.kid(memberId) }.collectAsState(initial = null)
    val family by remember(familyId) { vm.modules(familyId, "") }.collectAsState(initial = emptyList())
    val devices by vm.childDevices.collectAsState()
    LaunchedEffect(familyId) { vm.loadChildDevices(familyId) }
    val k = stored ?: KidProfileEntity(id = memberId, familyId = familyId)
    val open = KidAccess.modulesOf(k.modules)
    val order = KidAccess.order(k.navOrder)
    fun save(x: KidProfileEntity) = vm.saveKid(x)
    fun setOpen(mod: AppModule, on: Boolean) = save(k.copy(modules = AppModule.entries.filter { if (it == mod) on else it in open }.joinToString(",") { it.key }))
    var connect by remember { mutableStateOf(false) }
    var disconnect by remember { mutableStateOf(false) }
    val name = m?.displayName.orEmpty()

    Scaffold(contentWindowInsets = screenInsets(), topBar = {
        SfTopAppBar(title = { Text(stringResource(R.string.kp_title, name)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) } })
    }) { inner ->
        if (m == null || !parent) return@Scaffold
        LazyColumn(Modifier.testTag("kid_control_list"), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = inner.calculateTopPadding() + 8.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                val d = devices[memberId]
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.kp_device), style = MaterialTheme.typography.titleMedium)
                        Text(if (vm.isSignedIn) deviceStatus(d) else stringResource(R.string.family_needs_cloud))
                        if (vm.isSignedIn && d?.managed != false) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { connect = true }) { Text(stringResource(if ((d?.devices ?: 0) > 0) R.string.kp_connect_more else R.string.kp_connect)) }
                            if ((d?.devices ?: 0) > 0) OutlinedButton(onClick = { disconnect = true }) { Text(stringResource(R.string.kp_disconnect), color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
            item {
                SectionTitle(stringResource(R.string.kp_view))
                ChoiceIn(null, listOf("KID" to stringResource(R.string.kp_view_kid), "REGULAR" to stringResource(R.string.kp_view_regular)), if (k.view == "REGULAR") "REGULAR" else "KID") { save(k.copy(view = it)) }
                Text(stringResource(if (k.view == "REGULAR") R.string.kp_view_regular_sub else R.string.kp_view_kid_sub), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (k.view != "REGULAR") ChoiceIn(stringResource(R.string.kp_age), listOf("SMALL" to stringResource(R.string.kp_age_small), "BIG" to stringResource(R.string.kp_age_big)), if (k.age == "BIG") "BIG" else "SMALL") { save(k.copy(age = it)) }
            }
            item {
                SectionTitle(stringResource(R.string.kp_tabs))
                Text(stringResource(R.string.kp_tabs_sub), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(order.size, key = { "t" + order[it].key }) { i ->
                val t = order[i]
                fun move(d: Int) { val l = order.toMutableList(); val j = i + d; if (j in l.indices) { l[i] = l[j].also { l[j] = l[i] }; save(k.copy(navOrder = l.joinToString(",") { it.key })) } }
                ModuleLine(stringResource(t.title), t.module, t.module in open, family.firstOrNull { it.module == t.module }?.familyEnabled != false, { setOpen(t.module, it) }, { vm.setModule(familyId, t.module, true, null) }) {
                    Column {
                        IconButton(onClick = { move(-1) }, enabled = i > 0, modifier = Modifier.size(28.dp)) { Icon(Icons.Outlined.KeyboardArrowUp, stringResource(R.string.move_up)) }
                        IconButton(onClick = { move(1) }, enabled = i < order.lastIndex, modifier = Modifier.size(28.dp)) { Icon(Icons.Outlined.KeyboardArrowDown, stringResource(R.string.move_down)) }
                    }
                }
            }
            item {
                val tabs = order.filter { it.module in open }
                if (tabs.isNotEmpty()) ChoiceIn(stringResource(R.string.kp_first), tabs.map { it.key to stringResource(it.title) }, (tabs.firstOrNull { it.key == k.firstScreen } ?: tabs.first()).key) { save(k.copy(firstScreen = it)) }
                else Text(stringResource(R.string.kp_nothing_open), color = MaterialTheme.colorScheme.error)
            }
            if (AppModule.CHAT in open) item {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.kp_history), style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(R.string.kp_history_sub), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = k.history, onCheckedChange = { save(k.copy(history = it)) }, modifier = Modifier.testTag("open_history"))
                }
            }
            if (AppModule.CHAT in open) item {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.kp_installs), style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(R.string.kp_installs_sub), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = k.installs, onCheckedChange = { save(k.copy(installs = it)) }, modifier = Modifier.testTag("open_installs"))
                }
            }
            item { SectionTitle(stringResource(R.string.kp_more)) }
            val rest = AppModule.entries.filter { a -> KidTab.entries.none { it.module == a } }
            items(rest.size, key = { "m" + rest[it].key }) { i ->
                val a = rest[i]
                ModuleLine(stringResource(a.title), a, a in open, family.firstOrNull { it.module == a }?.familyEnabled != false, { setOpen(a, it) }, { vm.setModule(familyId, a, true, null) })
            }
            item { Text(stringResource(R.string.kp_enforced), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp)) }
        }
    }
    if (connect && m != null) ConnectDeviceDialog(m, vm) { connect = false }
    if (disconnect) AlertDialog(onDismissRequest = { disconnect = false }, title = { Text(stringResource(R.string.kp_disconnect)) }, text = { Text(stringResource(R.string.kp_disconnect_body, name)) },
        confirmButton = { TextButton(onClick = { disconnect = false; vm.disconnectChild(memberId, familyId) }) { Text(stringResource(R.string.kp_disconnect), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { disconnect = false }) { Text(stringResource(R.string.cancel)) } })
}

@Composable
private fun ModuleLine(title: String, mod: AppModule, on: Boolean, familyOn: Boolean, onSet: (Boolean) -> Unit, onFamily: () -> Unit, leading: @Composable () -> Unit = {}) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            leading()
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    if (mod in KidAccess.SENSITIVE) Icon(Icons.Outlined.Lock, null, Modifier.padding(start = 6.dp).size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (mod in KidAccess.SENSITIVE) Text(stringResource(R.string.kp_sensitive), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (on && !familyOn) TextButton(onClick = onFamily, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.kp_family_off)) }
            }
            Switch(checked = on, onCheckedChange = onSet, modifier = Modifier.testTag("open_${mod.key}"))
        }
    }
}

/** On the parents' home screen: people who are waiting to be let in. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PendingJoinCard(vm: AppViewModel, familyId: String) {
    val members by remember(familyId) { vm.members(familyId) }.collectAsState(initial = emptyList())
    members.filter { it.status == "PENDING" }.forEach { m ->
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer), modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("pending_join")) {
            Column(Modifier.padding(16.dp)) {
                Text(stringResource(R.string.kp_asks_to_join, m.displayName.ifBlank { "?" }), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.kp_join_as, stringResource(Role.parse(m.role).title)), style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.approve(m.id) }) { Text(stringResource(R.string.family_approve)) }
                    OutlinedButton(onClick = { vm.removeMember(m.id) }) { Text(stringResource(R.string.kp_decline)) }
                }
            }
        }
    }
}
