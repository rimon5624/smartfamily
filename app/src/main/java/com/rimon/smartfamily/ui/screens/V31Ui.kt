package com.rimon.smartfamily.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rimon.smartfamily.R
import com.rimon.smartfamily.data.db.BudgetEntryEntity
import com.rimon.smartfamily.data.db.FrequentItem
import com.rimon.smartfamily.smart.Anomalies
import com.rimon.smartfamily.smart.CardFile
import com.rimon.smartfamily.smart.CardSpend
import com.rimon.smartfamily.smart.Finance
import com.rimon.smartfamily.smart.FinanceReminders
import com.rimon.smartfamily.smart.ShopPlaces
import com.rimon.smartfamily.ui.ExtrasViewModel
import com.rimon.smartfamily.ui.Undo
import com.rimon.smartfamily.ui.components.AlertDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

// ---------------------------------------------------------------- sorting "Other"

/** Expenses of the last 90 days without a category, gathered by business: one answer sorts all of them. */
fun unsorted(entries: List<BudgetEntryEntity>, now: Long = System.currentTimeMillis()): List<Pair<String, List<BudgetEntryEntity>>> =
    entries.filter { it.deletedAt == null && it.kind == "EXPENSE" && it.category in setOf("other", "") && now - it.date < 90L * 86_400_000L }
        .groupBy { it.note.substringBefore(" · ").trim().lowercase() }
        .flatMap { (k, l) -> if (k.isBlank()) l.map { "" to listOf(it) } else listOf(l.first().note.substringBefore(" · ").trim() to l) }
        .sortedByDescending { (_, l) -> l.sumOf { it.amount } }

@Composable
fun SortOtherCard(vm: ExtrasViewModel, entries: List<BudgetEntryEntity>) {
    val list = remember(entries) { unsorted(entries) }
    if (list.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Card(onClick = { open = true }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer), modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("sort_other")) {
        Text("🏷 " + stringResource(R.string.so_card, list.sumOf { it.second.size }), Modifier.padding(14.dp), style = MaterialTheme.typography.titleSmall)
    }
    if (open) SortOtherDialog(vm, list) { open = false }
}

@Composable
private fun SortOtherDialog(vm: ExtrasViewModel, start: List<Pair<String, List<BudgetEntryEntity>>>, onDismiss: () -> Unit) {
    val list = remember { start }   // stays the same while sorting; each answer moves to the next
    var i by remember { mutableIntStateOf(0) }
    if (i >= list.size) { LaunchedEffect(Unit) { onDismiss() }; return }
    val (name, items) = list[i]
    var main by remember(i) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(name.ifBlank { stringResource(R.string.so_no_name) }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LinearProgressIndicator(progress = { i.toFloat() / list.size }, modifier = Modifier.fillMaxWidth())
                Text(CardSpend.money(Math.round(items.sumOf { it.amount } * 100) / 100.0) + if (items.size > 1) " · " + stringResource(R.string.so_times, items.size) else "", style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.so_help), style = MaterialTheme.typography.bodySmall)
                CategoryPicker(main) { main = it }
            }
        },
        confirmButton = { TextButton(enabled = main.isNotBlank() && main != "other", modifier = Modifier.testTag("so_next"), onClick = { vm.sortEntries(items, name, main); i++ }) { Text(stringResource(R.string.so_save)) } },
        dismissButton = { TextButton(onClick = { i++ }) { Text(stringResource(R.string.so_skip)) } },
    )
}

// ---------------------------------------------------------------- unusual charges

@Composable
fun AnomaliesCard(entries: List<Finance.Entry>, today: LocalDate) {
    val ctx = LocalContext.current
    val list = remember(entries, today) { Anomalies.find(entries, today, days = 31) }
    if (list.isEmpty()) return
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth().testTag("an_odd")) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("⚠️ " + stringResource(R.string.od_title), style = MaterialTheme.typography.titleSmall)
            list.take(5).forEach { a ->
                Text(FinanceReminders.oddTitle(ctx, a), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                Text(FinanceReminders.oddText(ctx, a), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

// ---------------------------------------------------------------- the card company's file

@Composable
fun ImportCardFile(familyId: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<CardFile.Match>?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            try {
                val rows = withContext(Dispatchers.IO) {
                    val b = ctx.contentResolver.openInputStream(uri)!!.use { s -> val o = java.io.ByteArrayOutputStream(); val p = ByteArray(16_384)
                        while (true) { val n = s.read(p); if (n < 0) break; o.write(p, 0, n); if (o.size() > 12_000_000) throw CardFile.Unreadable(false) }; o.toByteArray() }
                    CardFile.compare(ctx, familyId, CardFile.parse(b))
                }
                if (rows.isEmpty()) error = R.string.im_none else found = rows
            } catch (e: CardFile.Unreadable) { error = if (e.oldExcel) R.string.im_old else R.string.im_none }
            catch (e: Exception) { error = R.string.im_none }
            busy = false
        }
    }
    OutlinedButton(enabled = !busy, onClick = { pick.launch(arrayOf("*/*")) }, modifier = Modifier.testTag("im_open")) { Text("📄 " + stringResource(R.string.im_button)) }
    Text(stringResource(R.string.im_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    error?.let { e -> AlertDialog(onDismissRequest = { error = null }, title = { Text(stringResource(R.string.im_button)) }, text = { Text(stringResource(e)) }, confirmButton = { TextButton(onClick = { error = null }) { Text(stringResource(R.string.close)) } }) }
    found?.let { list -> ImportDialog(list, onDismiss = { found = null }) { chosen ->
        found = null
        scope.launch {
            val ids = withContext(Dispatchers.IO) { CardFile.add(ctx, familyId, chosen) }
            if (ids.isNotEmpty()) Undo.offer(R.string.im_done) { CardFile.undo(ctx, ids) }
        }
    } }
}

@Composable
fun ImportDialog(list: List<CardFile.Match>, onDismiss: () -> Unit, onAdd: (List<CardFile.Match>) -> Unit) {
    val fresh = remember(list) { list.filter { !it.known }.sortedByDescending { it.row.date } }
    var picked by remember(list) { mutableStateOf(fresh.filter { !it.skip && it.ils != 0.0 }.map { it.id }.toSet()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.im_title, fresh.size)) },
        text = {
            Column {
                Text(stringResource(R.string.im_sum, list.size, list.size - fresh.size), style = MaterialTheme.typography.bodySmall)
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    itemsIndexed(fresh, key = { _, m -> m.id }) { _, m ->
                        Row(Modifier.fillMaxWidth().clickable(enabled = m.ils != 0.0) { picked = if (m.id in picked) picked - m.id else picked + m.id }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(m.id in picked, enabled = m.ils != 0.0, onCheckedChange = { picked = if (it) picked + m.id else picked - m.id })
                            Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                                Text(m.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                                Text("${m.row.date.dayOfMonth}/${m.row.date.monthValue} · " + catLabel(m.category) + if (m.row.installments > 1) " · ${m.row.installment}/${m.row.installments}" else "", style = MaterialTheme.typography.bodySmall)
                            }
                            Text(if (m.ils != 0.0) CardSpend.money(m.ils) else CardSpend.money(m.row.amount, m.row.currency), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = picked.isNotEmpty(), modifier = Modifier.testTag("im_add"), onClick = { onAdd(fresh.filter { it.id in picked }) }) { Text(stringResource(R.string.im_add, picked.size)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

// ---------------------------------------------------------------- shopping

@Composable
fun RegularsDialog(list: List<FrequentItem>, onDismiss: () -> Unit, onAdd: (List<FrequentItem>) -> Unit) {
    var picked by remember { mutableStateOf(list.take(8).map { it.name }.toSet()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rg_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                list.forEach { f ->
                    Row(Modifier.fillMaxWidth().clickable { picked = if (f.name in picked) picked - f.name else picked + f.name }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(f.name in picked, { picked = if (it) picked + f.name else picked - f.name })
                        Text(f.name, Modifier.weight(1f)); Text(stringResource(R.string.so_times, f.times), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = picked.isNotEmpty(), modifier = Modifier.testTag("rg_add"), onClick = { onAdd(list.filter { it.name in picked }) }) { Text(stringResource(R.string.im_add, picked.size)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** "Remind me at the supermarket": the permissions one by one, and saving the place while being there. */
@Composable
fun ShopPlacesDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val places by ShopPlaces.places.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    LaunchedEffect(Unit) { ShopPlaces.load(ctx) }
    val fine = remember(tick) { ShopPlaces.hasFine(ctx) }; val bg = remember(tick) { ShopPlaces.hasBackground(ctx) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sp_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.sp_help), style = MaterialTheme.typography.bodyMedium)
                if (!fine) OutlinedButton(onClick = { ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }) { Text(stringResource(R.string.sp_allow)) }
                else if (!bg) { Text(stringResource(R.string.sp_always), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { ask.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) }) { Text(stringResource(R.string.sp_allow_always)) } }
                places.forEach { p ->
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("📍 " + p.name, Modifier.weight(1f)); TextButton(onClick = { scope.launch { ShopPlaces.remove(ctx, p.id) } }) { Text(stringResource(R.string.delete)) } }
                }
                if (fine) {
                    OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.sp_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(enabled = name.isNotBlank() && !busy, onClick = { scope.launch { busy = true; failed = !ShopPlaces.addHere(ctx, name); if (!failed) name = ""; busy = false } }) { Text("📍 " + stringResource(R.string.sp_here)) }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (failed) Text(stringResource(R.string.sp_failed), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}
