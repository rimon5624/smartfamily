package com.rimon.smartfamily.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rimon.smartfamily.R
import com.rimon.smartfamily.SmartFamilyApp
import com.rimon.smartfamily.model.AppModule
import com.rimon.smartfamily.smart.EmptyAreas
import com.rimon.smartfamily.smart.EmptyAreas.amountsHidden
import com.rimon.smartfamily.smart.Finance
import com.rimon.smartfamily.smart.Rates
import com.rimon.smartfamily.smart.SafeToSpend
import com.rimon.smartfamily.smart.ToCome
import com.rimon.smartfamily.sync.Rejected
import com.rimon.smartfamily.sync.SyncScheduler
import com.rimon.smartfamily.ui.ExtrasViewModel
import com.rimon.smartfamily.ui.components.AlertDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.abs

private fun nis(v: Double) = "₪" + "%,.0f".format(v)

/** Everything "how much can we spend today" needs, kept up to date. */
@Composable
fun rememberSafeToSpend(vm: ExtrasViewModel, familyId: String): Pair<SafeToSpend.Result?, List<ToCome.Item>> {
    val ctx = LocalContext.current
    val raw by remember(familyId) { vm.allBudget(familyId) }.collectAsState(initial = null)
    val bills by remember(familyId) { vm.bills(familyId) }.collectAsState(initial = emptyList())
    val tracks by remember(familyId) { vm.tracks(familyId) }.collectAsState(initial = emptyList())
    val planned by remember(familyId) { vm.plannedItems(familyId) }.collectAsState(initial = emptyList())
    val sources by remember(familyId) { vm.incomeSources(familyId) }.collectAsState(initial = emptyList())
    val limits by remember(familyId) { vm.limits(familyId) }.collectAsState(initial = emptyList())
    val tick by vm.ratesTick.collectAsState()
    val title = stringResource(R.string.mg_bill_title)
    LaunchedEffect(familyId, tracks.isNotEmpty()) { if (tracks.isNotEmpty()) vm.refreshMortgage() }
    return remember(raw, bills, tracks, planned, sources, limits, tick) {
        val list = raw ?: return@remember null to emptyList()
        val today = LocalDate.now(); val prime = Rates.prime(ctx); val cpi = Rates.cpi(ctx)
        val toCome = ToCome.of(list, bills, tracks, planned, today, prime, cpi, title)
        SafeToSpend.of(vm.toFinance(list), sources, limits.firstOrNull { it.category == "total" }?.monthly ?: 0.0, ToCome.sum(toCome), today) to
            ToCome.week(list, bills, tracks, today, prime, cpi, title)
    }
}

/** 3.0 the first card of "Now": what can be spent today, what is left this month, and what leaves the account this week. */
@Composable
fun MoneyTodayCard(vm: ExtrasViewModel, familyId: String, onOpen: () -> Unit, onSetUp: () -> Unit) {
    val ctx = LocalContext.current
    val (r, week) = rememberSafeToSpend(vm, familyId)
    var hidden by remember { mutableStateOf(ctx.amountsHidden) }
    fun show(v: Double) = if (hidden) "₪•••" else nis(v)
    Card(onClick = onOpen, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), modifier = Modifier.fillMaxWidth().testTag("now_money")) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(if (r != null && r.left < 0) R.string.st_over else R.string.st_today), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                IconButton(onClick = { hidden = !hidden; ctx.amountsHidden = hidden }) {
                    Icon(if (hidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, stringResource(R.string.st_hide))
                }
            }
            Column(Modifier.padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (r == null) {
                    Text(stringResource(R.string.st_setup), style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick = onSetUp) { Text(stringResource(R.string.sec_income)) }
                } else {
                    Text(show(if (r.left < 0) abs(r.left) else r.today), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("now_safe"),
                        color = if (r.left < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onPrimaryContainer)
                    Text(if (r.left < 0) stringResource(if (r.byCap) R.string.st_over_cap else R.string.st_over_sub, r.days) else stringResource(if (r.byCap) R.string.st_left_cap else R.string.st_left, show(r.left), r.days), style = MaterialTheme.typography.bodyMedium)
                    if (r.expectedIncome > 0) Text(stringResource(R.string.st_expected, show(r.expectedIncome)), style = MaterialTheme.typography.bodySmall)
                }
                if (week.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Text(stringResource(R.string.st_week), style = MaterialTheme.typography.titleSmall)
                    week.take(4).forEach { i ->
                        Row {
                            Text((if (i.kind == "MORTGAGE") "🏠 " else "🧾 ") + i.title + (i.date?.let { " · ${it.dayOfMonth}/${it.monthValue}" } ?: ""), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Text(i.amount?.let { show(it) } ?: "?", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (week.size > 4) Text(stringResource(R.string.st_more, week.size - 4), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/** 3.0: changes the server refused — they are on this phone only. */
@Composable
fun RejectedCard() {
    val ctx = LocalContext.current
    val k = remember { (ctx.applicationContext as SmartFamilyApp).container }
    val rows by k.rejected.rows.collectAsState()
    if (rows.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Card(onClick = { open = true }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth().testTag("now_rejected")) {
        Text("⚠️ " + stringResource(R.string.ns_title, rows.size), Modifier.padding(14.dp), style = MaterialTheme.typography.titleSmall)
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.ns_dialog)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.ns_body), style = MaterialTheme.typography.bodySmall)
                rows.forEach { r ->
                    HorizontalDivider()
                    Text(stringResource(Rejected.LABELS[r.table] ?: R.string.app_name) + if (r.title.isNotBlank()) " · " + r.title else "", fontWeight = FontWeight.SemiBold)
                    Text(stringResource(if (r.error.contains("row-level security", true)) R.string.ns_why_permission else R.string.ns_why_data), style = MaterialTheme.typography.bodySmall)
                    Row {
                        TextButton(onClick = { k.rejected.retry(r); SyncScheduler.requestSoon(ctx) }) { Text(stringResource(R.string.ns_retry)) }
                        TextButton(onClick = { k.rejected.dismiss(r) }) { Text(stringResource(R.string.ns_dismiss)) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.close)) } },
    )
}

/** 3.0: features that are on and empty — offer to hide them. Nothing is deleted. */
@Composable
fun EmptyAreasCard(familyId: String, on: Set<AppModule>, onHide: (List<AppModule>) -> Unit) {
    val ctx = LocalContext.current
    val k = remember { (ctx.applicationContext as SmartFamilyApp).container }
    var empty by remember { mutableStateOf<List<AppModule>>(emptyList()) }
    var quiet by remember { mutableStateOf(EmptyAreas.quiet(ctx)) }
    LaunchedEffect(familyId, on) { empty = withContext(Dispatchers.IO) { EmptyAreas.find(k.db, familyId, on) } }
    if (quiet || empty.size < 2) return
    var choose by remember { mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh), modifier = Modifier.fillMaxWidth().testTag("now_empty_areas")) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.ea_title, empty.size), style = MaterialTheme.typography.titleSmall)
            Text(empty.map { stringResource(it.title) }.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.ea_body), style = MaterialTheme.typography.bodySmall)
            Row {
                TextButton(onClick = { choose = true }, modifier = Modifier.testTag("ea_choose")) { Text(stringResource(R.string.ea_choose)) }
                TextButton(onClick = { EmptyAreas.later(ctx); quiet = true }) { Text(stringResource(R.string.ea_later)) }
            }
        }
    }
    if (choose) {
        var picked by remember { mutableStateOf(emptySet<AppModule>()) }
        AlertDialog(
            onDismissRequest = { choose = false },
            title = { Text(stringResource(R.string.ea_dialog)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    empty.forEach { m ->
                        Row(Modifier.fillMaxWidth().clickable { picked = if (m in picked) picked - m else picked + m }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(m in picked, { picked = if (it) picked + m else picked - m })
                            Text(stringResource(m.title))
                        }
                    }
                }
            },
            confirmButton = { TextButton(enabled = picked.isNotEmpty(), modifier = Modifier.testTag("ea_hide"), onClick = { choose = false; onHide(picked.toList()) }) { Text(stringResource(R.string.ea_hide)) } },
            dismissButton = { TextButton(onClick = { choose = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
