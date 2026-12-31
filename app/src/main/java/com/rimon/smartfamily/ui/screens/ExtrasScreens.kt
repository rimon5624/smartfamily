@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.rimon.smartfamily.ui.screens

import kotlinx.coroutines.launch
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.testTag
import androidx.compose.material.icons.outlined.MoreVert
import com.rimon.smartfamily.ui.components.SfTopAppBar
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import com.rimon.smartfamily.ui.components.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.rimon.smartfamily.R
import com.rimon.smartfamily.data.db.BudgetEntryEntity
import com.rimon.smartfamily.data.db.HomeEntryEntity
import com.rimon.smartfamily.data.db.MemberEntity
import com.rimon.smartfamily.data.db.PollEntity
import com.rimon.smartfamily.data.repo.Place
import com.rimon.smartfamily.ui.ExtrasViewModel
import com.rimon.smartfamily.ui.components.HelpButton
import com.rimon.smartfamily.ui.components.SectionTitle
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private val ymd = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
private fun dmy(ms: Long) = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(ms))
private fun money(v: Double) = "\u2066" + (if (v < 0) "−" else "") + "₪" + String.format(Locale.US, "%,.0f", kotlin.math.abs(v)) + "\u2069"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScreenScaffold(title: String, help: Int, onBack: () -> Unit, busy: Boolean, fab: (@Composable () -> Unit)? = null, actions: @Composable () -> Unit = {}, content: @Composable (PaddingValues) -> Unit) {
    Scaffold(contentWindowInsets = com.rimon.smartfamily.ui.components.screenInsets(), 
        topBar = {
            SfTopAppBar(
                title = { Text(title) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) } },
                actions = { actions(); HelpButton(help) },
            )
        },
        floatingActionButton = { fab?.invoke() },
    ) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            content(PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp))
        }
    }
}

@Composable
internal fun DateField(label: String, value: String, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.Box(modifier) { DateIn(label, value) { onPick(it) } } // 2.2: Hebrew / Gregorian picker
}

// =================== Travel ===================

private val TRIP_KINDS = listOf(
    "BEACH" to R.string.trip_beach, "NATURE" to R.string.trip_nature, "CAMPING" to R.string.trip_camping, "CITY" to R.string.trip_city,
    "HOTEL" to R.string.trip_hotel, "ABROAD" to R.string.trip_abroad, "SHABBAT" to R.string.trip_shabbat, "BABY" to R.string.trip_baby,
)

@Composable
fun TravelScreen(vm: ExtrasViewModel, viewer: Viewer, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val trips by remember(viewer.familyId) { vm.trips(viewer.familyId) }.collectAsState(initial = emptyList())
    val members by remember(viewer.familyId) { vm.members(viewer.familyId) }.collectAsState(initial = emptyList())
    val busy by vm.busy.collectAsState()
    var creating by remember { mutableStateOf(false) }
    ScreenScaffold(stringResource(R.string.mod_travel), R.string.help_travel, onBack, busy,
        fab = { if (!viewer.isChild) ExtendedFloatingActionButton(onClick = { creating = true }, icon = { Icon(Icons.Outlined.Add, null) }, text = { Text(stringResource(R.string.trip_new)) }) }) { pad ->
        LazyColumn(contentPadding = pad, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (trips.isEmpty()) item { Text(stringResource(R.string.trip_none), style = MaterialTheme.typography.bodyLarge) }
            items(trips, key = { it.id }) { t ->
                Card(Modifier.fillMaxWidth().clickable { onOpen(t.id) }) {
                    Column(Modifier.padding(16.dp)) {
                        Text(t.title, style = MaterialTheme.typography.titleMedium)
                        if (t.destination.isNotBlank()) Text("📍 " + t.destination, style = MaterialTheme.typography.bodyMedium)
                        Text(listOf(t.startDate, t.endDate).filter { it.isNotBlank() }.map { dateText(it) }.joinToString(" – "), style = MaterialTheme.typography.labelMedium)
                        if (t.weather.isNotBlank()) Text("🌤 " + t.weather, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
    if (creating) NewTripDialog(vm, members.filter { it.status == "ACTIVE" }, onDismiss = { creating = false }) { title, place, s, e, kinds, travelers ->
        creating = false
        vm.createTrip(viewer.familyId, title, place, s, e, kinds, travelers, onOpen)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewTripDialog(vm: ExtrasViewModel, members: List<MemberEntity>, onDismiss: () -> Unit, onCreate: (String, Place?, String, String, Set<String>, List<String>) -> Unit) {
    val places by vm.places.collectAsState()
    var title by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var place by remember { mutableStateOf<Place?>(null) }
    var start by rememberSaveable { mutableStateOf("") }
    var end by rememberSaveable { mutableStateOf("") }
    var kinds by rememberSaveable { mutableStateOf("") }
    var who by rememberSaveable { mutableStateOf(members.joinToString(",") { it.userId }) }
    val kindSet = kinds.split(',').filter { it.isNotBlank() }.toSet()
    val whoSet = who.split(',').filter { it.isNotBlank() }.toSet()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.trip_new)) },
        text = {
            LazyColumn {
                item {
                    OutlinedTextField(title, { title = it }, label = { Text(stringResource(R.string.trip_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(query, { query = it }, label = { Text(stringResource(R.string.trip_where)) }, singleLine = true, modifier = Modifier.weight(1f))
                        IconButton(onClick = { vm.searchPlace(query) }) { Icon(Icons.Outlined.Search, stringResource(R.string.trip_where)) }
                    }
                    place?.let { Text("📍 ${it.name}, ${it.country}", color = MaterialTheme.colorScheme.primary) }
                }
                if (place == null) items(places) { p ->
                    Text("${p.name}, ${p.country}", Modifier.fillMaxWidth().clickable { place = p; if (title.isBlank()) title = p.name }.padding(8.dp))
                }
                item {
                    Spacer(Modifier.height(8.dp))
                    DateField(stringResource(R.string.trip_from), start, { start = it; if (end.isBlank() || end < it) end = it }, Modifier.fillMaxWidth())
                    DateField(stringResource(R.string.trip_to), end, { end = it }, Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.trip_kind), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TRIP_KINDS.forEach { (k, label) ->
                            FilterChip(k in kindSet, { kinds = (if (k in kindSet) kindSet - k else kindSet + k).joinToString(",") }, { Text(stringResource(label)) })
                        }
                    }
                    Text(stringResource(R.string.trip_travelers), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        members.forEach { m ->
                            FilterChip(m.userId in whoSet, { who = (if (m.userId in whoSet) whoSet - m.userId else whoSet + m.userId).joinToString(",") }, { Text(m.displayName) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = title.isNotBlank() && start.isNotBlank(), onClick = { onCreate(title, place, start, end.ifBlank { start }, kindSet, whoSet.toList()) }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

private val ITEM_CATS = mapOf(
    "docs" to R.string.pcat_docs, "clothes" to R.string.pcat_clothes, "toiletries" to R.string.pcat_toiletries, "health" to R.string.pcat_health,
    "tech" to R.string.pcat_tech, "food" to R.string.pcat_food, "kids" to R.string.pcat_kids, "camping" to R.string.pcat_camping,
    "shabbat" to R.string.pcat_shabbat, "general" to R.string.pcat_general,
)

@Composable
fun TripScreen(vm: ExtrasViewModel, viewer: Viewer, tripId: String, onBack: () -> Unit, onLeaveHome: () -> Unit = {}) {
    val trip by remember(tripId) { vm.trip(tripId) }.collectAsState(initial = null)
    val items by remember(tripId) { vm.tripItems(tripId) }.collectAsState(initial = emptyList())
    val members by remember(viewer.familyId) { vm.members(viewer.familyId) }.collectAsState(initial = emptyList())
    val busy by vm.busy.collectAsState()
    var text by rememberSaveable { mutableStateOf("") }
    var mineOnly by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val t = trip ?: return
    val names = members.associate { it.userId to it.displayName }
    val shown = items.filter { !mineOnly || it.ownerId.isBlank() || it.ownerId == viewer.userId }
    val packed = shown.count { it.packed }
    ScreenScaffold(t.title, R.string.help_travel, onBack, busy, actions = {
        IconButton(onClick = { vm.regenerate(t) }) { Icon(Icons.Outlined.Refresh, stringResource(R.string.trip_regenerate)) }
        if (!viewer.isChild) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, stringResource(R.string.delete)) }
    }) { pad ->
        LazyColumn(contentPadding = pad) {
            item {
                if (t.destination.isNotBlank()) Text("📍 " + t.destination)
                if (t.weather.isNotBlank()) Text("🌤 " + t.weather, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                com.rimon.smartfamily.ui.components.ChecklistHeader(packed, shown.size) { vm.resetPacked(t) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(mineOnly, { mineOnly = !mineOnly }, { Text(stringResource(R.string.trip_mine)) })
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onLeaveHome) { Text("🏠 " + stringResource(R.string.kit_leave_home)) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(text, { text = it }, label = { Text(stringResource(R.string.trip_add_item)) }, singleLine = true, modifier = Modifier.weight(1f))
                    IconButton(enabled = text.isNotBlank(), onClick = { vm.addItem(t, text, if (mineOnly) viewer.userId else ""); text = "" }) { Icon(Icons.Outlined.Add, stringResource(R.string.trip_add_item)) }
                }
            }
            shown.groupBy { it.category }.forEach { (cat, list) ->
                item(key = "h$cat") { SectionTitle(stringResource(ITEM_CATS[cat] ?: R.string.pcat_general)) }
                items(list, key = { it.id }) { i ->
                    val who = listOfNotNull(names[i.ownerId]?.let { "👤 $it" }, names[i.packedBy]?.takeIf { i.packed }?.let { "✓ $it" })
                    com.rimon.smartfamily.ui.components.ChecklistRow(
                        i.title + if (i.qty > 1) " ×${i.qty}" else "", i.packed, { vm.togglePacked(i) },
                        subtitle = who.joinToString(" · ").ifBlank { null }, onDelete = { vm.deleteItem(i) },
                    ) {
                        var learnMenu by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { learnMenu = true }) { Icon(Icons.Outlined.MoreVert, null, tint = MaterialTheme.colorScheme.outline) }
                            androidx.compose.material3.DropdownMenu(learnMenu, { learnMenu = false }) {
                                androidx.compose.material3.DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, onClick = { learnMenu = false; vm.deleteItem(i) })
                                androidx.compose.material3.DropdownMenuItem(text = { Text(stringResource(R.string.trip_learn_skip)) }, onClick = { learnMenu = false; vm.learn(i, always = false) })
                                androidx.compose.material3.DropdownMenuItem(text = { Text(stringResource(R.string.trip_learn_always)) }, onClick = { learnMenu = false; vm.learn(i, always = true) })
                            }
                        }
                    }
                }
            }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(stringResource(R.string.trip_delete_q)) },
        confirmButton = { TextButton(onClick = { confirmDelete = false; vm.deleteTrip(t); onBack() }) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

// =================== Budget ===================

/**
 * Card charges and salaries from SMS (2.5 / 2.6): turn on; each one waits here with its original message —
 * "Add to budget" (the category can be changed and is remembered), "Not to the budget" (kept under "Rejected"),
 * and "Always add from …" makes a rule so the next one is added by itself.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CardChargesSection(vm: ExtrasViewModel, viewer: Viewer, onCards: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val pending by com.rimon.smartfamily.smart.CardSpend.pending.collectAsState()
    val rejected by com.rimon.smartfamily.smart.CardSpend.rejected.collectAsState()
    var on by remember { mutableStateOf(com.rimon.smartfamily.smart.CardSpend.enabled(context)) }
    LaunchedEffect(Unit) { com.rimon.smartfamily.smart.CardSpend.load(context) }
    val perm = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        on = ok; com.rimon.smartfamily.smart.CardSpend.setEnabled(context, ok)
    }
    val mine = pending.filter { it.familyId.isBlank() || it.familyId == viewer.familyId }
    var catFor by remember { mutableStateOf<String?>(null) }
    var original by remember { mutableStateOf<com.rimon.smartfamily.smart.CardCharge?>(null) }
    var rulePrompt by remember { mutableStateOf<com.rimon.smartfamily.smart.CardCharge?>(null) }
    var showRejected by remember { mutableStateOf(false) }
    var aliasFor by remember { mutableStateOf<com.rimon.smartfamily.smart.MerchantAlias?>(null) }
    var shekelsFor by remember { mutableStateOf<com.rimon.smartfamily.smart.CardCharge?>(null) }
    androidx.compose.material3.Card(Modifier.fillMaxWidth().testTag("cs_section")) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.cs_title), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(if (on) R.string.cs_on_sub else R.string.cs_off_sub), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                androidx.compose.material3.Switch(on, { want ->
                    if (!want) { on = false; com.rimon.smartfamily.smart.CardSpend.setEnabled(context, false) }
                    else if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECEIVE_SMS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        on = true; com.rimon.smartfamily.smart.CardSpend.setEnabled(context, true)
                    } else perm.launch(android.Manifest.permission.RECEIVE_SMS)
                }, modifier = Modifier.testTag("cs_toggle"))
            }
            mine.forEach { ch ->
                HorizontalDivider()
                val income = ch.kind == "INCOME"
                Text((if (income) "💰 +" else if (ch.kind == "REFUND") "↩ " + stringResource(R.string.cs_refund) + " " else "") + com.rimon.smartfamily.smart.CardSpend.format(ch) + " · " +
                    (if (income) stringResource(R.string.cs_income) else ch.merchant.ifBlank { stringResource(R.string.cs_unknown_merchant) }),
                    style = MaterialTheme.typography.bodyLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                Text(listOfNotNull(SimpleDateFormat("d/M HH:mm", Locale.getDefault()).format(java.util.Date(ch.at)),
                    ch.last4.takeIf { it.isNotBlank() }?.let { stringResource(R.string.cs_card, it) },
                    if (ch.installments > 1) stringResource(if (ch.installment <= 1) R.string.cs_spread else R.string.cs_installment_of, ch.installment.coerceAtLeast(1), ch.installments) else null,
                    if (income) null else catLabel(ch.category),
                    ch.raw.takeIf { it.isNotBlank() && it != ch.merchant }?.let { stringResource(R.string.cs_in_message, it) }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        scope.launch {
                            val ids = com.rimon.smartfamily.smart.CardSpend.approve(context, ch.id)
                            if (ids.isEmpty() && ch.currency != "ILS") shekelsFor = ch   // no exchange rate now: the amount is typed
                            if (ids.isNotEmpty() && !income && ch.merchant.isNotBlank() &&
                                com.rimon.smartfamily.smart.CardSpend.ruleFor(ch, com.rimon.smartfamily.smart.CardSpend.rules.value) == null) rulePrompt = ch
                        }
                    }, modifier = Modifier.testTag("cs_add")) { Text(stringResource(if (income) R.string.cs_add_income else R.string.cs_add)) }
                    if (!income) OutlinedButton(onClick = { catFor = ch.id }) { Text(stringResource(R.string.cs_category)) }
                    if (!income) TextButton(onClick = { aliasFor = com.rimon.smartfamily.smart.MerchantAlias(contains = ch.raw.ifBlank { ch.merchant }, name = "") },
                        modifier = Modifier.testTag("cs_alias")) { Text("✏️ " + stringResource(R.string.al_button)) }
                    TextButton(onClick = { original = ch }, modifier = Modifier.testTag("cs_original")) { Text(stringResource(R.string.pc_original)) }
                    TextButton(onClick = {
                        com.rimon.smartfamily.smart.CardSpend.reject(context, ch.id)
                        com.rimon.smartfamily.ui.Undo.offer(R.string.undo_rejected) { com.rimon.smartfamily.smart.CardSpend.restore(context, ch.id) }
                    }) { Text(stringResource(R.string.cs_not_mine)) }
                }
            }
            if (on) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onCards, modifier = Modifier.testTag("cs_cards")) { Text("💳 " + stringResource(R.string.cs_cards_rules)) }
                if (rejected.isNotEmpty()) TextButton(onClick = { showRejected = true }, modifier = Modifier.testTag("cs_rejected")) { Text("🗂 " + stringResource(R.string.rj_title, rejected.size)) }
            }
        }
    }
    aliasFor?.let { a -> AliasDialog(a, onDismiss = { aliasFor = null }) }
    shekelsFor?.let { ch ->
        var v by remember(ch.id) { mutableStateOf("") }
        AlertDialog(onDismissRequest = { shekelsFor = null }, title = { Text(stringResource(R.string.cs_shekels_q, com.rimon.smartfamily.smart.CardSpend.format(ch))) },
            text = { OutlinedTextField(v, { v = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text("₪") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)) },
            confirmButton = { TextButton(enabled = (v.toDoubleOrNull() ?: 0.0) > 0, onClick = { val x = v.toDouble(); scope.launch { com.rimon.smartfamily.smart.CardSpend.approve(context, ch.id, shekels = x) }; shekelsFor = null }) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton(onClick = { shekelsFor = null }) { Text(stringResource(R.string.cancel)) } })
    }
    catFor?.let { id ->
        var pick by remember(id) { mutableStateOf(pending.firstOrNull { it.id == id }?.category ?: "other") }
        AlertDialog(onDismissRequest = { catFor = null }, title = { Text(stringResource(R.string.cs_category)) },
            text = { Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) { CategoryPicker(pick, includeSalary = false) { pick = it } } },
            confirmButton = { TextButton(onClick = { com.rimon.smartfamily.smart.CardSpend.setCategory(context, id, pick); catFor = null }) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton(onClick = { catFor = null }) { Text(stringResource(R.string.cancel)) } })
    }
    original?.let { ch -> OriginalMessageDialog(ch.text.ifBlank { stringResource(R.string.cs_no_original) }, ch.sender, onSafeOpen = {}, onDismiss = { original = null }, showLinks = false) }
    rulePrompt?.let { ch ->
        AlertDialog(onDismissRequest = { rulePrompt = null }, title = { Text(stringResource(R.string.cs_rule_q_title)) },
            text = { Text(stringResource(R.string.cs_rule_q, ch.merchant, ch.last4.ifBlank { "—" }, catLabel(ch.category))) },
            confirmButton = { TextButton(onClick = {
                com.rimon.smartfamily.smart.CardSpend.saveRules(context, com.rimon.smartfamily.smart.CardSpend.rules.value +
                    com.rimon.smartfamily.smart.CardRule(last4 = ch.last4, merchant = ch.merchant, category = ch.category, action = "AUTO"))
                rulePrompt = null
            }, modifier = Modifier.testTag("cs_rule_yes")) { Text(stringResource(R.string.cs_rule_yes)) } },
            dismissButton = { TextButton(onClick = { rulePrompt = null }) { Text(stringResource(R.string.cs_rule_no)) } })
    }
    if (showRejected) RejectedListDialog(
        rejected.map { r -> RejectedRow(r.id, com.rimon.smartfamily.smart.CardSpend.format(r) + " · " + r.merchant.ifBlank { stringResource(R.string.cs_unknown_merchant) },
            r.last4.takeIf { it.isNotBlank() }?.let { stringResource(R.string.cs_card, it) } ?: "", r.text, r.sender, r.rejectedAt ?: r.at, byRule = r.reason == "RULE") },
        onRestore = { com.rimon.smartfamily.smart.CardSpend.restore(context, it) }, onForget = { com.rimon.smartfamily.smart.CardSpend.forget(context, it) },
        onClear = { com.rimon.smartfamily.smart.CardSpend.clearRejected(context) }, onDismiss = { showRejected = false })
}

val BUDGET_CATS = listOf(
    "food" to R.string.bcat_food, "home" to R.string.bcat_home, "housing" to R.string.bcat_housing, "bills" to R.string.bcat_bills,
    "phone" to R.string.bcat_phone, "insurance" to R.string.bcat_insurance, "kids" to R.string.bcat_kids, "education" to R.string.bcat_education,
    "car" to R.string.bcat_car, "transit" to R.string.bcat_transit, "health" to R.string.bcat_health, "beauty" to R.string.bcat_beauty,
    "clothes" to R.string.bcat_clothes, "fun" to R.string.bcat_fun, "vacation" to R.string.bcat_vacation, "subscriptions" to R.string.bcat_subscriptions,
    "pets" to R.string.bcat_pets, "gifts" to R.string.bcat_gifts, "donations" to R.string.bcat_donations, "savings" to R.string.bcat_savings,
    "salary" to R.string.bcat_salary, "other" to R.string.bcat_other,
)

/** "נובמבר 2026". */
fun salaryMonthName(m: java.time.YearMonth): String =
    SimpleDateFormat("LLLL yyyy", Locale.getDefault()).format(Calendar.getInstance().apply { clear(); set(m.year, m.monthValue - 1, 1) }.time)

/** 2.7 income categories (keys in Finance.INCOME_KEYS). */
val INCOME_CATS = listOf(
    "salary" to R.string.bcat_salary, "bonus" to R.string.icat_bonus, "refund" to R.string.icat_refund, "gift_in" to R.string.icat_gift,
    "sale" to R.string.icat_sale, "allowance" to R.string.icat_allowance, "rent_in" to R.string.icat_rent, "income_other" to R.string.icat_other,
)

/** 2.6 sub-categories: stored as "main.sub" (e.g. "food.super"); totals and limits count by the main category. */
val SUB_CATS: Map<String, List<Pair<String, Int>>> = mapOf(
    "food" to listOf("super" to R.string.bsub_super, "restaurant" to R.string.bsub_restaurant, "delivery" to R.string.bsub_delivery, "bakery" to R.string.bsub_bakery),
    "home" to listOf("furniture" to R.string.bsub_furniture, "electric" to R.string.bsub_electric, "diy" to R.string.bsub_diy, "cleaning" to R.string.bsub_cleaning, "lighting" to R.string.bsub_lighting, "renovation" to R.string.bsub_renovation),
    "housing" to listOf("mortgage" to R.string.bsub_mortgage, "rent" to R.string.bsub_rent, "vaad" to R.string.bsub_vaad),
    "bills" to listOf("electricity" to R.string.bsub_electricity, "water" to R.string.bsub_water, "gas" to R.string.bsub_gas, "arnona" to R.string.bsub_arnona),
    "phone" to listOf("mobile" to R.string.bsub_mobile, "internet" to R.string.bsub_internet),
    "insurance" to listOf("health" to R.string.bsub_ins_health, "car" to R.string.bsub_ins_car, "home" to R.string.bsub_ins_home, "life" to R.string.bsub_ins_life),
    "kids" to listOf("kindergarten" to R.string.bsub_kindergarten, "activities" to R.string.bsub_activities, "toys" to R.string.bsub_toys),
    "education" to listOf("school" to R.string.bsub_school, "courses" to R.string.bsub_courses, "books" to R.string.bsub_books),
    "car" to listOf("fuel" to R.string.bsub_fuel, "parking" to R.string.bsub_parking, "garage" to R.string.bsub_garage, "tolls" to R.string.bsub_tolls),
    "health" to listOf("pharm" to R.string.bsub_pharm, "doctor" to R.string.bsub_doctor, "dental" to R.string.bsub_dental, "optics" to R.string.bsub_optics),
    "fun" to listOf("cinema" to R.string.bsub_cinema, "games" to R.string.bsub_games, "outings" to R.string.bsub_outings),
    "subscriptions" to listOf("streaming" to R.string.bsub_streaming, "gym" to R.string.bsub_gym, "apps" to R.string.bsub_apps),
)

fun mainCat(k: String) = k.substringBefore('.')

/** "אוכל · סופר" for "food.super". */
@Composable
fun catLabel(k: String): String {
    val main = mainCat(k)
    val m = stringResource((BUDGET_CATS + INCOME_CATS).firstOrNull { it.first == main }?.second ?: R.string.bcat_other)
    val sub = k.substringAfter('.', "").takeIf { it.isNotBlank() }?.let { sk -> SUB_CATS[main]?.firstOrNull { it.first == sk }?.second }
    return if (sub != null) m + " · " + stringResource(sub) else m
}

/** Main category chips, and the sub-categories of the chosen one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoryPicker(value: String, includeSalary: Boolean = true, income: Boolean = false, onChange: (String) -> Unit) {
    val main = mainCat(value)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            // 2.7: an income picks from the income categories; an expense never shows them
            (if (income) INCOME_CATS else BUDGET_CATS.filter { it.first != "salary" }).forEach { (k, label) -> FilterChip(main == k, { onChange(k) }, { Text(stringResource(label)) }) }
        }
        if (!income) SUB_CATS[main]?.let { subs ->
            Text(stringResource(R.string.bsub_title), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                subs.forEach { (sk, label) ->
                    val key = "$main.$sk"
                    FilterChip(value == key, { onChange(if (value == key) main else key) }, { Text(stringResource(label)) })
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BudgetScreen(vm: ExtrasViewModel, viewer: Viewer, onBack: () -> Unit, onMoney: (Int) -> Unit = {}, onCards: () -> Unit = {}) {
    com.rimon.smartfamily.security.SensitiveScreen()

    val now = remember { Calendar.getInstance() }
    var year by rememberSaveable { mutableIntStateOf(now.get(Calendar.YEAR)) }
    var month by rememberSaveable { mutableIntStateOf(now.get(Calendar.MONTH)) }
    val entries by remember(viewer.familyId, year, month) { vm.month(viewer.familyId, year, month) }.collectAsState(initial = emptyList())
    val limits by remember(viewer.familyId) { vm.limits(viewer.familyId) }.collectAsState(initial = emptyList())
    val busy by vm.busy.collectAsState()
    var editing by remember { mutableStateOf<BudgetEntryEntity?>(null) }
    var limitFor by remember { mutableStateOf<String?>(null) }
    val exporter = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) vm.exportCsv(uri, entries)
    }
    val receiptPick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.receipt(viewer.familyId, uri)
    }
    val income = entries.filter { it.kind == "INCOME" }.sumOf { it.amount }
    val expense = entries.filter { it.kind == "EXPENSE" }.sumOf { it.amount }
    val byCat = entries.filter { it.kind == "EXPENSE" }.groupBy { mainCat(it.category) }.mapValues { e -> e.value.sumOf { it.amount } }
    val monthLabel = remember(year, month) { SimpleDateFormat("LLLL yyyy", Locale.getDefault()).format(Calendar.getInstance().apply { clear(); set(year, month, 1) }.time) }
    fun shift(d: Int) { val c = Calendar.getInstance().apply { clear(); set(year, month, 1); add(Calendar.MONTH, d) }; year = c.get(Calendar.YEAR); month = c.get(Calendar.MONTH) }
    val dayInMonth = remember(year, month) {
        val c = Calendar.getInstance()
        if (c.get(Calendar.YEAR) == year && c.get(Calendar.MONTH) == month) c.timeInMillis else Calendar.getInstance().apply { clear(); set(year, month, 1, 12, 0) }.timeInMillis
    }

    ScreenScaffold(stringResource(R.string.mod_budget), R.string.help_budget, onBack, busy,
        fab = { if (!viewer.isChild) ExtendedFloatingActionButton(modifier = Modifier.testTag("budget_fab"), onClick = { editing = vm.newEntry(viewer.familyId, viewer.userId, dayInMonth) }, icon = { Icon(Icons.Outlined.Add, null) }, text = { Text(stringResource(R.string.budget_add)) }) }) { pad ->
        LazyColumn(contentPadding = pad, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // 2.5: card charges read from SMS, waiting for "Add" / "Not mine"
            if (!viewer.isChild) item { CardChargesSection(vm, viewer, onCards) }
            item {
                if (!com.rimon.smartfamily.ui.components.LocalEmbedded.current) androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item { androidx.compose.material3.AssistChip(onClick = { onMoney(0) }, label = { Text("🧾 " + stringResource(R.string.money_bills)) }) }
                    item { androidx.compose.material3.AssistChip(onClick = { onMoney(1) }, label = { Text("🐷 " + stringResource(R.string.money_pocket)) }) }
                    item { androidx.compose.material3.AssistChip(onClick = { onMoney(2) }, label = { Text("🎯 " + stringResource(R.string.money_goals)) }) }
                    item { androidx.compose.material3.AssistChip(onClick = { onMoney(3) }, label = { Text("🤝 " + stringResource(R.string.money_splits)) }) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { shift(-1) }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.bsal_prev)) }
                    Text(monthLabel, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    IconButton(onClick = { shift(1) }) { Icon(Icons.AutoMirrored.Outlined.ArrowForward, stringResource(R.string.bsal_next)) }
                }
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp)) {
                        Column(Modifier.weight(1f)) { Text(stringResource(R.string.budget_income)); Text(money(income), style = MaterialTheme.typography.titleLarge) }
                        Column(Modifier.weight(1f)) { Text(stringResource(R.string.budget_expense)); Text(money(expense), style = MaterialTheme.typography.titleLarge) }
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.budget_balance))
                            Text(money(income - expense), style = MaterialTheme.typography.titleLarge, color = if (income - expense < 0) MaterialTheme.colorScheme.error else Color.Unspecified)
                        }
                    }
                }
                // BUD-3 forecast and 6-month comparison
                val isThisMonth = year == now.get(Calendar.YEAR) && month == now.get(Calendar.MONTH)
                val allForForecast by remember(viewer.familyId) { vm.allBudget(viewer.familyId) }.collectAsState(initial = emptyList())
                // 2.9: what is still going to leave the account this month — the mortgage, bills and planned expenses
                val bills by remember(viewer.familyId) { vm.bills(viewer.familyId) }.collectAsState(initial = emptyList())
                val tracks by remember(viewer.familyId) { vm.tracks(viewer.familyId) }.collectAsState(initial = emptyList())
                val plannedItems by remember(viewer.familyId) { vm.plannedItems(viewer.familyId) }.collectAsState(initial = emptyList())
                val tick by vm.ratesTick.collectAsState()
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val mortgageTitle = stringResource(R.string.mg_bill_title)
                androidx.compose.runtime.LaunchedEffect(viewer.familyId, tracks.isNotEmpty()) { if (tracks.isNotEmpty() && !viewer.isChild) vm.refreshMortgage() }
                val toCome = remember(allForForecast, bills, tracks, plannedItems, tick) {
                    com.rimon.smartfamily.smart.ToCome.of(allForForecast, bills, tracks, plannedItems, java.time.LocalDate.now(),
                        com.rimon.smartfamily.smart.Rates.prime(ctx), com.rimon.smartfamily.smart.Rates.cpi(ctx), mortgageTitle)
                }
                if (isThisMonth && toCome.isNotEmpty()) ToComeCard(toCome, income - expense)
                if (!viewer.isChild) SortOtherCard(vm, allForForecast)
                // 2.7: the same forecast as the analysis screen — today's pace blended with the 3-month habit
                val forecast = remember(allForForecast, toCome) {
                    val z = java.time.ZoneId.systemDefault()
                    com.rimon.smartfamily.smart.Finance.forecast(allForForecast.filter { it.deletedAt == null }.map {
                        com.rimon.smartfamily.smart.Finance.Entry(it.amount, it.category, it.note, java.time.Instant.ofEpochMilli(it.date).atZone(z).toLocalDate(), it.kind == "INCOME", it.monthly, until = it.untilMonth)
                    }, java.time.LocalDate.now(z), com.rimon.smartfamily.smart.ToCome.sum(toCome.filter { it.kind != "PLANNED" }), com.rimon.smartfamily.smart.ToCome.sum(toCome.filter { it.kind == "PLANNED" }))
                }
                if (isThisMonth && (expense > 0 || toCome.isNotEmpty())) {
                    Text(stringResource(R.string.budget_forecast, money(forecast)), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
                }
                // 2.7: the overall monthly cap
                val totalCap = limits.firstOrNull { it.category == "total" }?.monthly ?: 0.0
                if (totalCap > 0) {
                    val over = expense > totalCap
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp).clickable(enabled = !viewer.isChild) { limitFor = "total" }.testTag("budget_total_cap")) {
                        Row { Text("Σ " + stringResource(R.string.budget_total), Modifier.weight(1f), fontWeight = FontWeight.SemiBold); Text(stringResource(R.string.budget_total_of, money(expense), money(totalCap))) }
                        LinearProgressIndicator(progress = { (expense / totalCap).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            color = if (over || expense >= totalCap * 0.8) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                        if (isThisMonth && (expense > 0 || toCome.isNotEmpty())) {
                            val f = maxOf(forecast, expense)
                            Text(if (f > totalCap) stringResource(R.string.budget_total_will_exceed, money(f - totalCap)) else stringResource(R.string.budget_total_left, money(totalCap - expense)),
                                style = MaterialTheme.typography.labelMedium, color = if (f > totalCap) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                val all by remember(viewer.familyId) { vm.allBudget(viewer.familyId) }.collectAsState(initial = emptyList())
                val months = (5 downTo 0).map { back -> Calendar.getInstance().apply { clear(); set(year, month, 1); add(Calendar.MONTH, -back) } }
                val sums = months.map { m ->
                    val from = m.timeInMillis; val to = (m.clone() as Calendar).apply { add(Calendar.MONTH, 1) }.timeInMillis
                    val key = "%04d-%02d".format(Locale.US, m.get(Calendar.YEAR), m.get(Calendar.MONTH) + 1)
                    all.filter { it.kind == "EXPENSE" && it.deletedAt == null && (it.date in from until to || (it.monthly && it.date < to && (it.untilMonth.isBlank() || it.untilMonth >= key))) }.sumOf { it.amount }
                }
                if (sums.count { it > 0 } >= 2) {
                    val barColor = MaterialTheme.colorScheme.primary
                    val maxV = sums.max().coerceAtLeast(1.0)
                    Row(Modifier.fillMaxWidth().height(110.dp).padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                        sums.forEachIndexed { i, v ->
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height((80 * v / maxV).dp.coerceAtLeast(2.dp)).clip(androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                                    .background(if (i == 5) barColor else barColor.copy(alpha = 0.4f)))
                                Text(SimpleDateFormat("MMM", Locale.getDefault()).format(months[i].time), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                SectionTitle(stringResource(R.string.budget_by_category))
            }
            items(BUDGET_CATS.filter { (k, _) -> k != "salary" && ((byCat[k] ?: 0.0) > 0 || limits.any { it.category == k && it.monthly > 0 }) }, key = { "c" + it.first }) { (k, label) ->
                val spent = byCat[k] ?: 0.0
                val limit = limits.firstOrNull { it.category == k }?.monthly ?: 0.0
                Column(Modifier.fillMaxWidth().clickable(enabled = !viewer.isChild) { limitFor = k }) {
                    Row { Text(stringResource(label), Modifier.weight(1f)); Text(money(spent) + if (limit > 0) " / " + money(limit) else "") }
                    if (limit > 0) LinearProgressIndicator(
                        progress = { (spent / limit).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(),
                        color = if (spent > limit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                }
            }
            item {
                androidx.compose.foundation.layout.FlowRow {
                    TextButton(enabled = !viewer.isChild, onClick = { receiptPick.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text("🧾 " + stringResource(R.string.receipt_scan)) }
                    TextButton(enabled = !viewer.isChild, onClick = { limitFor = if (limits.any { it.category == "total" && it.monthly > 0 }) "food" else "total" }) { Text(stringResource(R.string.budget_set_limit)) }
                    TextButton(enabled = entries.isNotEmpty(), onClick = { exporter.launch("budget-%04d-%02d.csv".format(year, month + 1)) }) { Text(stringResource(R.string.budget_export)) }
                }
                SectionTitle(stringResource(R.string.budget_entries))
            }
            items(entries, key = { it.id }) { e ->
                Row(Modifier.fillMaxWidth().clickable(enabled = !viewer.isChild) { editing = e }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        val sal = runCatching { java.time.YearMonth.parse(e.forMonth) }.getOrNull()
                        Text(e.note.ifBlank { catLabel(e.category) } + if (sal != null) " · " + stringResource(R.string.bsal_for, salaryMonthName(sal)) else "")
                        Text((if (e.monthly) "🔁 " + stringResource(R.string.budget_monthly) + (if (e.untilMonth.isNotBlank()) " " + stringResource(R.string.mg_until, e.untilMonth.takeLast(2) + "/" + e.untilMonth.take(4)) else "") + " · " else "") + dmy(e.date), style = MaterialTheme.typography.labelSmall)
                    }
                    Text((if (e.kind == "INCOME" || e.amount < 0) "+" else "−") + money(kotlin.math.abs(e.amount)), fontWeight = FontWeight.Bold,
                        color = if (e.kind == "INCOME" || e.amount < 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
    editing?.let { e -> BudgetEntryDialog(e, onDismiss = { editing = null }, onDelete = { vm.deleteEntry(e); editing = null }) { vm.saveEntry(it); editing = null } }
    limitFor?.let { k ->
        LimitDialog(k, limits.firstOrNull { it.category == k }?.monthly ?: 0.0, onDismiss = { limitFor = null }) { cat, v -> vm.setLimit(viewer.familyId, cat, v); limitFor = null }
    }
}

/** 2.9 "Still to leave this month": each payment with its day, and what is left after all of them. */
@Composable
private fun ToComeCard(items: List<com.rimon.smartfamily.smart.ToCome.Item>, balance: Double) {
    var open by rememberSaveable { mutableStateOf(false) }
    val sum = com.rimon.smartfamily.smart.ToCome.sum(items)
    Card(onClick = { open = !open }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer), modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("budget_to_come")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row { Text(stringResource(R.string.tc_title), Modifier.weight(1f), fontWeight = FontWeight.SemiBold); Text(money(sum), fontWeight = FontWeight.SemiBold) }
            (if (open) items else items.take(3)).forEach { i ->
                Row {
                    Text((when (i.kind) { "MORTGAGE" -> "🏠 "; "PLANNED" -> "🗓 "; else -> "🧾 " }) + i.title + (i.date?.let { " · ${it.dayOfMonth}/${it.monthValue}" } ?: ""), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    if (i.amount != null) Text(money(i.amount), style = MaterialTheme.typography.bodyMedium)
                }
                if (i.amount == null) Text("⚠️ " + stringResource(R.string.tc_prime_missing), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.clickable { com.rimon.smartfamily.MainActivity.pendingRoute.value = "finance/mortgage" })
            }
            if (items.size > 3 && !open) Text(stringResource(R.string.tc_more, items.size - 3), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            androidx.compose.material3.HorizontalDivider()
            Row { Text(stringResource(R.string.tc_left), Modifier.weight(1f)); Text(money(balance - sum), fontWeight = FontWeight.Bold, color = if (balance - sum < 0) MaterialTheme.colorScheme.error else Color.Unspecified) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BudgetEntryDialog(e: BudgetEntryEntity, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (BudgetEntryEntity) -> Unit) {
    var kind by remember { mutableStateOf(e.kind) }
    // 2.8: a refund is an expense below zero (it lowers its category), shown here as its own kind
    var refund by remember { mutableStateOf(e.kind == "EXPENSE" && e.amount < 0) }
    var amount by remember { mutableStateOf(if (e.amount == 0.0) "" else kotlin.math.abs(e.amount).toString()) }
    var until by remember { mutableStateOf(runCatching { java.time.YearMonth.parse(e.untilMonth) }.getOrNull()) }
    var alias by remember { mutableStateOf(false) }
    var cat by remember { mutableStateOf(e.category) }
    var note by remember { mutableStateOf(e.note) }
    var monthly by remember { mutableStateOf(e.monthly) }
    var date by remember { mutableStateOf(ymd.format(Date(e.date))) }
    var forMonth by remember { mutableStateOf(runCatching { java.time.YearMonth.parse(e.forMonth) }.getOrNull()) }
    val paidOn = runCatching { java.time.LocalDate.parse(date) }.getOrNull() ?: java.time.LocalDate.now()
    val salaryFor = forMonth ?: com.rimon.smartfamily.smart.Finance.salaryMonthOf(paidOn)
    if (alias) AliasDialog(com.rimon.smartfamily.smart.MerchantAlias(contains = e.note.substringBefore(" · "), name = ""), onDismiss = { alias = false; onDismiss() })
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.budget_add)) },
        text = {
            // 2.7: scrolls, so the date and the "every month" switch are always reachable
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("budget_dialog")) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(kind == "EXPENSE" && !refund, { kind = "EXPENSE"; refund = false; if (com.rimon.smartfamily.smart.Finance.isIncomeCat(cat)) cat = "other" }, { Text(stringResource(R.string.budget_expense)) })
                    FilterChip(kind == "INCOME", { kind = "INCOME"; refund = false; if (!com.rimon.smartfamily.smart.Finance.isIncomeCat(cat)) cat = "salary" }, { Text(stringResource(R.string.budget_income)) })
                    FilterChip(refund, { kind = "EXPENSE"; refund = true; monthly = false; if (com.rimon.smartfamily.smart.Finance.isIncomeCat(cat)) cat = "other" }, { Text(stringResource(R.string.cs_refund)) })
                }
                if (refund) Text(stringResource(R.string.budget_refund_help), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(amount, { amount = it.filter { ch -> ch.isDigit() || ch == '.' } }, label = { Text("₪") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(note, { note = it }, label = { Text(stringResource(R.string.budget_note)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (e.note.isNotBlank() && kind == "EXPENSE") TextButton(onClick = { alias = true }, modifier = Modifier.testTag("entry_alias")) { Text("✏️ " + stringResource(R.string.al_button)) }
                CategoryPicker(cat, income = kind == "INCOME") { cat = it }
                DateField(stringResource(R.string.budget_date), date, { date = it }, Modifier.fillMaxWidth())
                if (kind == "INCOME" && mainCat(cat) == "salary") {
                    // 2.7: the month the salary is for (paid by the 15th → the month before)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                        Text(stringResource(R.string.bsal_for_label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        IconButton(onClick = { forMonth = salaryFor.minusMonths(1) }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.bsal_prev)) }
                        Text(salaryMonthName(salaryFor), style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("salary_month"))
                        IconButton(onClick = { forMonth = salaryFor.plusMonths(1) }) { Icon(Icons.AutoMirrored.Outlined.ArrowForward, stringResource(R.string.bsal_next)) }
                    }
                }
                if (!refund) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                    Switch(monthly, { monthly = it }, modifier = Modifier.testTag("budget_monthly")); Spacer(Modifier.size(8.dp))
                    Column {
                        Text(stringResource(if (kind == "INCOME") R.string.budget_monthly_in_title else R.string.budget_monthly_title), style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(if (kind == "INCOME") R.string.budget_monthly_in_help else R.string.budget_monthly_help), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                // 2.8: a fixed entry can end without losing its past months
                if (monthly) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(until == null, { until = null }, { Text(stringResource(R.string.budget_no_end)) })
                        FilterChip(until != null, { if (until == null) until = java.time.YearMonth.now() }, { Text(stringResource(R.string.budget_until)) }, modifier = Modifier.testTag("budget_until"))
                    }
                    until?.let { u ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.budget_last_month), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            IconButton(onClick = { until = u.minusMonths(1) }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.bsal_prev)) }
                            Text(salaryMonthName(u), style = MaterialTheme.typography.titleSmall)
                            IconButton(onClick = { until = u.plusMonths(1) }) { Icon(Icons.AutoMirrored.Outlined.ArrowForward, stringResource(R.string.bsal_next)) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = (amount.toDoubleOrNull() ?: 0.0) > 0, onClick = {
                onSave(e.copy(kind = kind, amount = if (refund) -amount.toDouble() else amount.toDouble(), untilMonth = if (monthly) until?.toString().orEmpty() else "", category = cat, note = note.trim(), monthly = monthly,
                    forMonth = if (kind == "INCOME" && mainCat(cat) == "salary") salaryFor.toString() else "",
                    date = runCatching { ymd.parse(date)!!.time + 12 * 3_600_000L }.getOrDefault(e.date)))
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            androidx.compose.foundation.layout.FlowRow {
                if (e.amount != 0.0) TextButton(onClick = onDelete) { Text(stringResource(R.string.delete)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LimitDialog(initialCat: String, current: Double, onDismiss: () -> Unit, onSave: (String, Double) -> Unit) {
    var cat by remember { mutableStateOf(initialCat) }
    var v by remember { mutableStateOf(if (current > 0) current.toLong().toString() else "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.budget_set_limit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                // 2.7: an overall cap for all expenses, then the categories
                FilterChip(cat == "total", { cat = "total" }, { Text("Σ " + stringResource(R.string.budget_total)) }, modifier = Modifier.testTag("limit_total"))
                Text(stringResource(R.string.budget_total_help), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.size(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BUDGET_CATS.filter { it.first != "salary" }.forEach { (k, label) -> FilterChip(cat == k, { cat = k }, { Text(stringResource(label)) }) }
                }
                OutlinedTextField(v, { v = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.budget_limit_monthly)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { onSave(cat, v.toDoubleOrNull() ?: 0.0) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

// =================== Home book & knowledge box ===================

/** The end of validity as the entries keep it, from "yyyy-MM-dd". */
internal fun entryDate(s: String): Long? = s.takeIf { it.isNotBlank() }?.let { runCatching { ymd.parse(it)!!.time }.getOrNull() }

private val HOME_KINDS = listOf("CONTACT" to R.string.hk_contact, "SERVICE" to R.string.hk_service, "WARRANTY" to R.string.hk_warranty, "DOCUMENT" to R.string.hk_document, "NOTE" to R.string.hk_note)
private val KNOW_KINDS = listOf("HOWTO" to R.string.hk_howto, "NOTE" to R.string.hk_note, "CONTACT" to R.string.hk_contact)

@Composable
fun HomeBookScreen(vm: ExtrasViewModel, viewer: Viewer, startTab: Int, onBack: () -> Unit, onExtras: (Int) -> Unit = {}) {
    com.rimon.smartfamily.security.SensitiveScreen()

    val embedded = com.rimon.smartfamily.ui.components.LocalEmbedded.current
    var tab by rememberSaveable { mutableIntStateOf(startTab) }
    val section = if (tab == 0) "HOME" else "KNOWLEDGE"
    val entries by remember(viewer.familyId, section) { vm.section(viewer.familyId, section) }.collectAsState(initial = emptyList())
    val busy by vm.busy.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<HomeEntryEntity?>(null) }
    val context = LocalContext.current
    val soon = System.currentTimeMillis() + 30 * 86_400_000L
    val shown = entries.filter { query.isBlank() || listOf(it.title, it.body, it.tags, it.phone).any { s -> s.contains(query, true) } }
    ScreenScaffold(stringResource(if (tab == 0) R.string.mod_homebook else R.string.mod_knowledge), R.string.help_homebook, onBack, busy,
        fab = { if (!viewer.isChild) ExtendedFloatingActionButton(onClick = { editing = vm.newHomeEntry(viewer.familyId, viewer.userId, section) }, icon = { Icon(Icons.Outlined.Add, null) }, text = { Text(stringResource(R.string.hb_add)) }) }) { pad ->
        if (com.rimon.smartfamily.ui.components.LocalFixedTab.current == null) TabRow(tab) {
            Tab(tab == 0, { tab = 0 }, text = { Text(stringResource(R.string.mod_homebook)) })
            Tab(tab == 1, { tab = 1 }, text = { Text(stringResource(R.string.mod_knowledge)) })
        }
        LazyColumn(contentPadding = pad, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!embedded) item {
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item { androidx.compose.material3.AssistChip(onClick = { onExtras(0) }, label = { Text("🔧 " + stringResource(R.string.hx_repairs)) }) }
                    item { androidx.compose.material3.AssistChip(onClick = { onExtras(1) }, label = { Text("📈 " + stringResource(R.string.hx_meters)) }) }
                    item { androidx.compose.material3.AssistChip(onClick = { onExtras(2) }, label = { Text("🧰 " + stringResource(R.string.hx_kits)) }) }
                    item { androidx.compose.material3.AssistChip(onClick = { onExtras(3) }, label = { Text("🔒 " + stringResource(R.string.hx_secrets)) }) }
                }
            }
            item { OutlinedTextField(query, { query = it }, leadingIcon = { Icon(Icons.Outlined.Search, null) }, placeholder = { Text(stringResource(R.string.hb_search)) }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
            if (shown.isEmpty()) item { Text(stringResource(if (tab == 0) R.string.hb_empty_home else R.string.hb_empty_knowledge)) }
            items(shown, key = { it.id }) { e ->
                val expiring = e.expiresAt != null && e.expiresAt < soon
                Card(Modifier.fillMaxWidth().clickable(enabled = !viewer.isChild) { editing = e },
                    colors = if (expiring) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer) else CardDefaults.cardColors()) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (e.pinned) Icon(Icons.Outlined.PushPin, null, Modifier.size(16.dp))
                            Text(e.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            if (e.phone.isNotBlank()) IconButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + e.phone))) } }) { Icon(Icons.Outlined.Call, e.phone) }
                            if (e.url.isNotBlank()) IconButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(e.url))) } }) { Icon(Icons.Outlined.Link, e.url) }
                        }
                        if (e.body.isNotBlank()) Text(e.body, style = MaterialTheme.typography.bodyMedium, maxLines = 8)
                        e.expiresAt?.let { Text(stringResource(R.string.hb_expires, dmy(it)), style = MaterialTheme.typography.labelMedium, fontWeight = if (expiring) FontWeight.Bold else null) }
                        EntryFiles(e, canEdit = !viewer.isChild)
                        if (e.tags.isNotBlank()) Text(e.tags.split(',').joinToString(" ") { "#" + it.trim() }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
    editing?.let { e -> HomeEntryDialog(vm, e, if (e.section == "HOME") HOME_KINDS else KNOW_KINDS, onDismiss = { editing = null }, onDelete = { vm.deleteHomeEntry(e); editing = null }) { vm.saveHomeEntry(it); editing = null } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeEntryDialog(vm: ExtrasViewModel, e: HomeEntryEntity, kinds: List<Pair<String, Int>>, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (HomeEntryEntity) -> Unit) {
    var kind by remember { mutableStateOf(e.kind) }
    var title by remember { mutableStateOf(e.title) }
    var body by remember { mutableStateOf(e.body) }
    var phone by remember { mutableStateOf(e.phone) }
    var url by remember { mutableStateOf(e.url) }
    var tags by remember { mutableStateOf(e.tags) }
    var pinned by remember { mutableStateOf(e.pinned) }
    var expires by remember { mutableStateOf(e.expiresAt?.let { ymd.format(Date(it)) }.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.hb_add)) },
        text = {
            LazyColumn {
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { kinds.forEach { (k, l) -> FilterChip(kind == k, { kind = k }, { Text(stringResource(l)) }) } }
                    OutlinedTextField(title, { title = it }, label = { Text(stringResource(R.string.hb_title)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(body, { body = it }, label = { Text(stringResource(R.string.hb_body)) }, minLines = 3, modifier = Modifier.fillMaxWidth())
                    if (e.section == "KNOWLEDGE") TextButton(enabled = body.isNotBlank(), onClick = { vm.polish(e.copy(title = title, body = body)) { body = it } }) {
                        Icon(Icons.Outlined.AutoAwesome, null); Spacer(Modifier.size(6.dp)); Text(stringResource(R.string.hb_polish))
                    }
                    if (kind in setOf("CONTACT", "SERVICE", "WARRANTY")) OutlinedTextField(phone, { phone = it }, label = { Text(stringResource(R.string.hb_phone)) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(url, { url = it }, label = { Text(stringResource(R.string.hb_url)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (kind in setOf("WARRANTY", "DOCUMENT", "SERVICE")) {
                        DateField(stringResource(R.string.hb_expiry), expires, { expires = it }, Modifier.fillMaxWidth())
                        if (expires.isNotBlank()) TextButton(onClick = { expires = "" }) { Text(stringResource(R.string.hb_no_expiry)) }
                    }
                    OutlinedTextField(tags, { tags = it }, label = { Text(stringResource(R.string.hb_tags)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) { Switch(pinned, { pinned = it }); Spacer(Modifier.size(8.dp)); Text(stringResource(R.string.hb_pinned)) }
                    Text(stringResource(R.string.hb_no_secrets), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = title.isNotBlank(), onClick = {
                onSave(e.copy(kind = kind, title = title.trim(), body = body.trim(), phone = phone.trim(), url = url.trim(), tags = tags.trim(), pinned = pinned,
                    expiresAt = expires.takeIf { it.isNotBlank() }?.let { runCatching { ymd.parse(it)!!.time }.getOrNull() }))
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            androidx.compose.foundation.layout.FlowRow {
                if (e.title.isNotBlank()) TextButton(onClick = onDelete) { Text(stringResource(R.string.delete)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

// =================== Polls ===================

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun PollsScreen(vm: ExtrasViewModel, viewer: Viewer, onBack: () -> Unit) {
    val polls by remember(viewer.familyId) { vm.polls(viewer.familyId) }.collectAsState(initial = emptyList())
    val votes by remember(viewer.familyId) { vm.votes(viewer.familyId) }.collectAsState(initial = emptyList())
    val members by remember(viewer.familyId) { vm.members(viewer.familyId) }.collectAsState(initial = emptyList())
    val busy by vm.busy.collectAsState()
    var creating by remember { mutableStateOf(false) }
    val names = members.associate { it.userId to it.displayName }
    ScreenScaffold(stringResource(R.string.mod_polls), R.string.help_polls, onBack, busy,
        fab = { ExtendedFloatingActionButton(onClick = { creating = true }, icon = { Icon(Icons.Outlined.Add, null) }, text = { Text(stringResource(R.string.poll_new)) }) }) { pad ->
        LazyColumn(contentPadding = pad, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (polls.isEmpty()) item { Text(stringResource(R.string.poll_none)) }
            items(polls, key = { it.id }) { p ->
                val pv = votes.filter { it.pollId == p.id && it.deletedAt == null }
                val options = p.options.split('\n')
                val closed = p.closed || (p.closesAt in 1 until System.currentTimeMillis())
                val my = pv.firstOrNull { it.userId == viewer.userId }?.choices?.split(',')?.mapNotNull { it.toIntOrNull() }.orEmpty()
                val voters = pv.filter { it.choices.isNotBlank() }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(p.question, style = MaterialTheme.typography.titleMedium)
                        Text(
                            listOfNotNull(
                                names[p.createdBy], stringResource(R.string.poll_voted, voters.size),
                                if (p.multi) stringResource(R.string.poll_multi) else null,
                                if (p.anonymous) stringResource(R.string.poll_anonymous) else null,
                                if (closed) stringResource(R.string.poll_closed_label) else if (p.closesAt > 0) stringResource(R.string.poll_until, dmy(p.closesAt)) else null,
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Spacer(Modifier.height(8.dp))
                        options.forEachIndexed { i, o ->
                            val who = voters.filter { i.toString() in it.choices.split(',') }
                            val frac = if (voters.isEmpty()) 0f else who.size / voters.size.toFloat()
                            Column(Modifier.fillMaxWidth().clickable(enabled = !closed) { vm.vote(p, i) }.padding(vertical = 6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text((if (i in my) "● " else "○ ") + o, Modifier.weight(1f), fontWeight = if (i in my) FontWeight.Bold else null)
                                    Text("${who.size}")
                                }
                                LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth().padding(top = 2.dp))
                                if (!p.anonymous && who.isNotEmpty()) Text(who.mapNotNull { names[it.userId] }.joinToString(", "), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        val best = options.indices.maxByOrNull { i -> voters.count { i.toString() in it.choices.split(',') } }
                        if (!viewer.isChild && best != null && voters.isNotEmpty()) {
                            var dayPick by remember { mutableStateOf(false) }
                            androidx.compose.foundation.layout.FlowRow {
                                TextButton(onClick = { vm.pollToShopping(p, options[best]) }) { Text(stringResource(R.string.poll_to_shopping)) }
                                TextButton(onClick = { dayPick = true }) { Text(stringResource(R.string.poll_to_meal)) }
                            }
                            if (dayPick) {
                                val st = androidx.compose.material3.rememberDatePickerState(initialSelectedDateMillis = System.currentTimeMillis())
                                androidx.compose.material3.DatePickerDialog(onDismissRequest = { dayPick = false },
                                    confirmButton = { TextButton(onClick = {
                                        val ms = st.selectedDateMillis ?: System.currentTimeMillis()
                                        vm.pollToMeal(p, options[best], java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString()); dayPick = false
                                    }) { Text(stringResource(R.string.ok)) } }) { androidx.compose.material3.DatePicker(st) }
                            }
                        }
                        if (p.createdBy == viewer.userId || viewer.canManage) androidx.compose.foundation.layout.FlowRow {
                            if (!closed) TextButton(onClick = { vm.closePoll(p) }) { Text(stringResource(R.string.poll_close)) }
                            TextButton(onClick = { vm.deletePoll(p) }) { Text(stringResource(R.string.delete)) }
                        }
                    }
                }
            }
        }
    }
    if (creating) NewPollDialog(onDismiss = { creating = false }) { q, opts, multi, anon, until ->
        creating = false
        vm.createPoll(viewer.familyId, q, opts, multi, anon, until)
    }
}

@Composable
internal fun NewPollDialog(onDismiss: () -> Unit, onCreate: (String, List<String>, Boolean, Boolean, Long) -> Unit) {
    var q by rememberSaveable { mutableStateOf("") }
    var opts by rememberSaveable { mutableStateOf("\n") }
    var multi by rememberSaveable { mutableStateOf(false) }
    var anon by rememberSaveable { mutableStateOf(false) }
    var until by rememberSaveable { mutableStateOf("") }
    val list = opts.split('\n')
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.poll_new)) },
        text = {
            LazyColumn {
                item { OutlinedTextField(q, { q = it }, label = { Text(stringResource(R.string.poll_question)) }, modifier = Modifier.fillMaxWidth()) }
                items(list.size) { i ->
                    OutlinedTextField(list[i], { v ->
                        val l = list.toMutableList(); l[i] = v.replace("\n", " ")
                        if (i == l.lastIndex && v.isNotBlank() && l.size < 10) l.add("")
                        opts = l.joinToString("\n")
                    }, label = { Text(stringResource(R.string.poll_option, i + 1)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) { Switch(multi, { multi = it }); Spacer(Modifier.size(8.dp)); Text(stringResource(R.string.poll_multi)) }
                    Row(verticalAlignment = Alignment.CenterVertically) { Switch(anon, { anon = it }); Spacer(Modifier.size(8.dp)); Text(stringResource(R.string.poll_anonymous)) }
                    DateField(stringResource(R.string.poll_closes), until, { until = it }, Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            val valid = q.isNotBlank() && list.count { it.isNotBlank() } >= 2
            TextButton(enabled = valid, onClick = {
                onCreate(q, list.filter { it.isNotBlank() }, multi, anon, until.takeIf { it.isNotBlank() }?.let { runCatching { ymd.parse(it)!!.time + 86_399_000L }.getOrNull() } ?: 0L)
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
