@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.rimon.smartfamily.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Refresh
import com.rimon.smartfamily.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.rimon.smartfamily.R
import com.rimon.smartfamily.data.db.IncomeSourceEntity
import com.rimon.smartfamily.data.db.MortgageTrackEntity
import com.rimon.smartfamily.data.db.PlannedExpenseEntity
import com.rimon.smartfamily.smart.CardInfo
import com.rimon.smartfamily.smart.CardRule
import com.rimon.smartfamily.smart.CardSpend
import com.rimon.smartfamily.smart.Finance
import com.rimon.smartfamily.ui.FinanceViewModel
import com.rimon.smartfamily.ui.components.SfTopAppBar
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

/** Money with its sign kept on the left in Hebrew too (LTR isolate). */
private fun ils(v: Double) = "\u2066" + (if (v < 0) "−" else "") + "₪" + String.format(Locale.US, "%,.0f", kotlin.math.abs(v)) + "\u2069"
/** 2.7: numbers are typed left-to-right (so "-0.75" shows as typed), aligned to the reading side. */
@Composable
private fun numStyle() = androidx.compose.material3.LocalTextStyle.current.copy(
    textDirection = androidx.compose.ui.text.style.TextDirection.Ltr,
    textAlign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) androidx.compose.ui.text.style.TextAlign.Right else androidx.compose.ui.text.style.TextAlign.Left,
)

private fun parseNum(s: String) = s.replace(",", "").trim().toDoubleOrNull()

/** 2.6 money tools: analysis · planned expenses · incomes & maaser · cards & rules · mortgage. */
@Composable
fun FinanceScreen(vm: FinanceViewModel, viewer: Viewer, key: String, onBack: () -> Unit, onSection: (String) -> Unit) {
    com.rimon.smartfamily.security.SensitiveScreen()
    val title = stringResource(when (key) { "planned" -> R.string.sec_planned; "mortgage" -> R.string.sec_mortgage; "income" -> R.string.sec_income; "cards" -> R.string.sec_cards; else -> R.string.sec_analysis })
    var fab by remember { mutableStateOf<(() -> Unit)?>(null) }
    Scaffold(contentWindowInsets = com.rimon.smartfamily.ui.components.screenInsets(), 
        topBar = { SfTopAppBar(title = { Text(title) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) } }) },
        floatingActionButton = { fab?.let { f -> if (!viewer.isChild) ExtendedFloatingActionButton(onClick = f, icon = { Icon(Icons.Outlined.Add, null) }, text = { Text(stringResource(R.string.fin_add)) }, modifier = Modifier.testTag("fin_fab")) } },
    ) { inner ->
        Box(Modifier.padding(top = inner.calculateTopPadding()).fillMaxSize().testTag("fin_$key")) {
            when (key) {
                "planned" -> PlannedSection(vm, viewer) { fab = it }
                "mortgage" -> MortgageSection(vm, viewer) { fab = it }
                "income" -> IncomeSection(vm, viewer) { fab = it }
                "cards" -> CardsSection(viewer) { fab = it }
                else -> { fab = null; AnalysisSection(vm, viewer, onSection) }
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun KeyValue(k: String, v: String, strong: Boolean = false) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(k, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(v, style = if (strong) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium, fontWeight = if (strong) FontWeight.Bold else null)
    }
}

/** A horizontal bar with a mark for the average — readable in RTL and LTR. */
@Composable
private fun CompareBar(value: Double, average: Double, max: Double, over: Boolean) {
    val bar = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val mark = MaterialTheme.colorScheme.onSurface
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(Modifier.fillMaxWidth().height(12.dp)) {
        val w = size.width; val h = size.height
        fun x(v: Double) = (v / max).toFloat().coerceIn(0f, 1f) * w
        drawRoundRect(track, size = Size(w, h), cornerRadius = CornerRadius(h / 2))
        val vw = x(value)
        drawRoundRect(bar, topLeft = Offset(if (rtl) w - vw else 0f, 0f), size = Size(vw, h), cornerRadius = CornerRadius(h / 2))
        if (average > 0) { val ax = x(average); val px = if (rtl) w - ax else ax; drawRect(mark, topLeft = Offset(px - 1.5f, -2f), size = Size(3f, h + 4f)) }
    }
}

// =============================================================================== analysis
@Composable
private fun AnalysisSection(vm: FinanceViewModel, viewer: Viewer, onSection: (String) -> Unit) {
    val context = LocalContext.current
    val raw by remember(viewer.familyId) { vm.entries(viewer.familyId) }.collectAsState(initial = emptyList())
    val bills by remember(viewer.familyId) { vm.bills(viewer.familyId) }.collectAsState(initial = emptyList())
    val planned by remember(viewer.familyId) { vm.planned(viewer.familyId) }.collectAsState(initial = emptyList())
    val incomes by remember(viewer.familyId) { vm.incomes(viewer.familyId) }.collectAsState(initial = emptyList())
    val tracks by remember(viewer.familyId) { vm.tracks(viewer.familyId) }.collectAsState(initial = emptyList())
    val prime by vm.prime.collectAsState()
    val cpi by vm.cpi.collectAsState()
    val maaserOn by vm.maaserOn.collectAsState()
    val maaserPct by vm.maaserPercent.collectAsState()
    LaunchedEffect(Unit) { CardSpend.load(context); CardSpend.refreshDeleted(context); vm.refreshRates() }
    val entries = remember(raw) { raw.filter { it.deletedAt == null }.map { vm.toFinance(it) } }
    val today = LocalDate.now(vm.zone)
    var ym by remember { mutableStateOf(YearMonth.from(today)) }
    var yearView by remember { mutableStateOf(false) }
    val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
    val current = ym == YearMonth.from(today)
    val income = Finance.total(entries, ym, true)
    val expense = Finance.total(entries, ym, false)
    val byCat = Finance.byCategory(entries, ym)
    val avg = Finance.average(entries, ym)
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                val sb = StringBuilder("﻿month,category,expense,income\n")
                Finance.monthsSoFar(ym.year, today).forEach { y ->
                    Finance.byCategory(entries, y).forEach { (k, v) -> sb.append("${y},$k,${"%.2f".format(Locale.US, v)},\n") }
                    sb.append("${y},total,${"%.2f".format(Locale.US, Finance.total(entries, y, false))},${"%.2f".format(Locale.US, Finance.total(entries, y, true))}\n") }
                out.write(sb.toString().toByteArray())
            }
        }
    }

    LazyColumn(contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { ym = if (yearView) ym.minusYears(1) else ym.minusMonths(1) }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.bsal_prev)) }
                Text(if (yearView) ym.year.toString() else ym.month.getDisplayName(TextStyle.FULL_STANDALONE, locale) + " " + ym.year,
                    Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                IconButton(onClick = { ym = if (yearView) ym.plusYears(1) else ym.plusMonths(1) }) { Icon(Icons.AutoMirrored.Outlined.ArrowForward, stringResource(R.string.bsal_next)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(!yearView, { yearView = false }, { Text(stringResource(R.string.an_month)) })
                FilterChip(yearView, { yearView = true }, { Text(stringResource(R.string.an_year)) }, modifier = Modifier.testTag("an_year"))
            }
        }
        if (yearView) {
            item { YearView(entries, ym.year, locale) }
            item { OutlinedButton(onClick = { exporter.launch("budget-${ym.year}.csv") }) { Text(stringResource(R.string.an_export_year)) } }
            return@LazyColumn
        }
        if (current) item { AnomaliesCard(entries, today) }
        item {
            SectionCard(stringResource(R.string.an_summary)) {
                KeyValue(stringResource(R.string.budget_income), ils(income))
                KeyValue(stringResource(R.string.budget_expense), ils(expense))
                KeyValue(stringResource(R.string.an_left), ils(income - expense), strong = true)
                if (income > 0) Text(stringResource(R.string.an_saving_rate, Finance.savingsRate(income, expense)), style = MaterialTheme.typography.bodySmall)
                if (current) {
                    // 2.9: also what is due today, what waits for "Paid", and the mortgage — the same list as in the budget
                    val toCome = com.rimon.smartfamily.smart.ToCome.of(raw, bills, tracks, planned, today, prime, cpi, stringResource(R.string.mg_bill_title))
                    val fixedToCome = com.rimon.smartfamily.smart.ToCome.sum(toCome.filter { it.kind != "PLANNED" })
                    val plannedNow = com.rimon.smartfamily.smart.ToCome.sum(toCome.filter { it.kind == "PLANNED" })
                    val f = Finance.forecast(entries, today, fixedToCome, plannedNow)
                    HorizontalDivider()
                    KeyValue(stringResource(R.string.an_forecast), ils(f), strong = true)
                    Text(stringResource(R.string.an_forecast_sub, ils(fixedToCome), ils(plannedNow)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        val anomalies = if (current) Finance.anomalies(entries, today) else emptyList()
        if (anomalies.isNotEmpty()) item {
            SectionCard(stringResource(R.string.an_anomalies)) {
                anomalies.forEach { a -> Text("⚠️ " + stringResource(R.string.an_anomaly, catLabel(a.category), a.pct, ils(a.average)), style = MaterialTheme.typography.bodyMedium) }
            }
        }
        item {
            SectionCard(stringResource(R.string.an_by_cat)) {
                if (byCat.isEmpty()) Text(stringResource(R.string.an_nothing), style = MaterialTheme.typography.bodySmall)
                val max = (byCat.values + avg.values).maxOrNull() ?: 1.0
                byCat.entries.sortedByDescending { it.value }.forEach { (k, v) ->
                    val a = avg[k] ?: 0.0
                    Column(Modifier.testTag("an_cat_$k")) {
                        Row { Text(catLabel(k), Modifier.weight(1f)); Text(ils(v) + if (a > 0) "  (" + stringResource(R.string.an_avg_short, ils(a)) + ")" else "", style = MaterialTheme.typography.bodySmall) }
                        CompareBar(v, a, max, over = a > 0 && v > a * 1.3)
                    }
                }
                Text(stringResource(R.string.an_bar_help), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val top = Finance.topMerchants(entries, ym)
        if (top.isNotEmpty()) item {
            SectionCard(stringResource(R.string.an_top)) { top.forEach { t -> KeyValue("${t.name} (${t.count})", ils(t.total)) } }
        }
        val subs = Finance.subscriptions(entries, today, bills.filter { it.deletedAt == null }.map { it.title })
        if (current && subs.isNotEmpty() && !viewer.isChild) item {
            SectionCard(stringResource(R.string.an_subs)) {
                Text(stringResource(R.string.an_subs_sub), style = MaterialTheme.typography.bodySmall)
                subs.forEach { s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${s.merchant} · ${ils(s.amount)}", Modifier.weight(1f))
                        TextButton(onClick = { vm.addAsSubscription(viewer.familyId, viewer.userId, s) }) { Text(stringResource(R.string.an_sub_add)) }
                    }
                }
            }
        }
        item { CashflowCard(vm, ym, entries, incomes, bills, planned, tracks, locale) }
        if (maaserOn) item {
            val yIncome = Finance.yearTotal(entries, ym.year, today, true)
            val yDon = Finance.yearOf(entries, ym.year, today, "donations")
            SectionCard(stringResource(R.string.mz_title, ym.year)) {
                KeyValue(stringResource(R.string.mz_income), ils(yIncome))
                KeyValue(stringResource(R.string.mz_due, maaserPct.toInt()), ils(yIncome * maaserPct / 100))
                KeyValue(stringResource(R.string.mz_given), ils(yDon))
                val open = Finance.maaserOpen(yIncome, yDon, maaserPct)
                KeyValue(stringResource(if (open >= 0) R.string.mz_open else R.string.mz_ahead), ils(kotlin.math.abs(open)), strong = true)
            }
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("planned" to R.string.sec_planned, "income" to R.string.sec_income, "cards" to R.string.sec_cards, "mortgage" to R.string.sec_mortgage).forEach { (k, l) ->
                    OutlinedButton(onClick = { onSection(k) }) { Text(stringResource(l)) }
                }
            }
        }
    }
}

@Composable
private fun YearView(entries: List<Finance.Entry>, year: Int, locale: Locale) {
    val months = (1..12).map { YearMonth.of(year, it) }
    // 2.8: months that have not come yet stay empty (fixed entries were counted in them)
    val past = Finance.monthsSoFar(year, LocalDate.now())
    val inc = months.map { if (it in past) Finance.total(entries, it, true) else 0.0 }
    val exp = months.map { if (it in past) Finance.total(entries, it, false) else 0.0 }
    val max = ((inc + exp).maxOrNull() ?: 1.0).coerceAtLeast(1.0)
    val cats = HashMap<String, Double>()
    past.forEach { m -> Finance.byCategory(entries, m).forEach { (k, v) -> cats[k] = (cats[k] ?: 0.0) + v } }
    val green = MaterialTheme.colorScheme.tertiary
    val red = MaterialTheme.colorScheme.error
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionCard(stringResource(R.string.an_year_summary, year)) {
            KeyValue(stringResource(R.string.budget_income), ils(inc.sum()))
            KeyValue(stringResource(R.string.budget_expense), ils(exp.sum()))
            KeyValue(stringResource(R.string.an_left), ils(inc.sum() - exp.sum()), strong = true)
            months.forEachIndexed { i, m ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(m.month.getDisplayName(TextStyle.SHORT_STANDALONE, locale), Modifier.width(44.dp), style = MaterialTheme.typography.labelMedium)
                    Column(Modifier.weight(1f)) {
                        Canvas(Modifier.fillMaxWidth().height(6.dp)) { drawRect(green, size = Size((inc[i] / max).toFloat() * size.width, size.height)) }
                        Spacer(Modifier.height(2.dp))
                        Canvas(Modifier.fillMaxWidth().height(6.dp)) { drawRect(red, size = Size((exp[i] / max).toFloat() * size.width, size.height)) }
                    }
                }
            }
            Text(stringResource(R.string.an_year_legend), style = MaterialTheme.typography.labelSmall)
        }
        SectionCard(stringResource(R.string.an_by_cat)) {
            cats.entries.sortedByDescending { it.value }.forEach { (k, v) -> KeyValue(catLabel(k), ils(v) + "  (" + stringResource(R.string.an_per_month, ils(v / past.size.coerceAtLeast(1))) + ")") }
        }
    }
}

/** What comes in and goes out this month, by day: salaries, bills, card billing days, mortgage, planned. */
@Composable
private fun CashflowCard(vm: FinanceViewModel, ym: YearMonth, entries: List<Finance.Entry>, incomes: List<IncomeSourceEntity>, bills: List<com.rimon.smartfamily.data.db.RecurringPaymentEntity>,
                         planned: List<PlannedExpenseEntity>, tracks: List<MortgageTrackEntity>, locale: Locale) {
    data class Flow(val day: Int, val label: String, val amount: Double, val inflow: Boolean)
    val rows = mutableListOf<Flow>()
    incomes.filter { it.active && it.deletedAt == null }.forEach { i ->
        val sm = Finance.expectedSalaryMonth(ym.atDay(i.payDay.coerceIn(1, ym.lengthOfMonth())), i.payDay)
        val amount = Finance.sourceAverage(entries, i.title, i.earner, sm.plusMonths(1)) ?: i.expectedNet
        rows += Flow(i.payDay.coerceIn(1, ym.lengthOfMonth()), "💰 " + i.title, amount, true) }
    bills.filter { it.deletedAt == null && it.active }.forEach { b ->
        // 2.8: also after "Paid" moved the next date on
        val d = runCatching { LocalDate.parse(b.nextDate) }.getOrNull()?.let { Finance.billDateIn(it, com.rimon.smartfamily.smart.Bills.months(b.period), ym) }
        if (d != null) rows += Flow(d.dayOfMonth, "🧾 " + b.title, b.amount, false)
    }
    CardSpend.cycles(ym.atDay(1)).forEach { cy -> if (YearMonth.from(cy.billing) == ym && (cy.statement?.amount ?: cy.sum) > 0) rows += Flow(cy.billing.dayOfMonth, "💳 " + cy.card.name.ifBlank { "…" + cy.card.last4 }, cy.statement?.amount ?: cy.sum, false) }
    // 2.8: a mortgage that is also in the bills is counted once
    val mortgageName = stringResource(R.string.mg_bill_title)
    val inBills = bills.any { it.deletedAt == null && it.active && (it.category == "housing.mortgage" || it.title == mortgageName) }
    if (tracks.isNotEmpty() && !inBills) {
        val pay = com.rimon.smartfamily.smart.Mortgage.paymentIn(tracks, ym, vm.prime.value, vm.cpi.value) ?: 0.0
        if (pay > 0) rows += Flow(tracks.first().payDay.coerceIn(1, ym.lengthOfMonth()), "🏠 " + stringResource(R.string.mg_bill_title), pay, false)
    }
    planned.filter { it.status == "PLANNED" && it.targetMonth == ym.toString() && it.parentId.isBlank() }.forEach { p ->
        val inc = Finance.isIncomeCat(p.category)
        rows += Flow(ym.lengthOfMonth(), (if (inc) "💰 " else "🗓 ") + p.title, p.estimate, inc) }
    SectionCard(stringResource(R.string.an_cashflow)) {
        if (rows.isEmpty()) Text(stringResource(R.string.an_cashflow_empty), style = MaterialTheme.typography.bodySmall)
        var running = 0.0
        rows.sortedWith(compareBy({ it.day }, { !it.inflow })).forEach { r ->
            running += if (r.inflow) r.amount else -r.amount
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${r.day}/${ym.monthValue}", Modifier.width(48.dp), style = MaterialTheme.typography.labelMedium)
                Text(r.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                Text("\u2066" + (if (r.inflow) "+" else "−") + ils(r.amount) + "\u2069", color = if (r.inflow) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (rows.isNotEmpty()) { HorizontalDivider(); KeyValue(stringResource(R.string.an_cashflow_net), ils(running), strong = true) }
    }
}

// =============================================================================== planned one-off expenses
@Composable
private fun PlannedSection(vm: FinanceViewModel, viewer: Viewer, setFab: ((() -> Unit)?) -> Unit) {
    val list by remember(viewer.familyId) { vm.planned(viewer.familyId) }.collectAsState(initial = emptyList())
    var editing by remember { mutableStateOf<PlannedExpenseEntity?>(null) }
    var doneFor by remember { mutableStateOf<PlannedExpenseEntity?>(null) }
    var saveFor by remember { mutableStateOf<PlannedExpenseEntity?>(null) }
    LaunchedEffect(viewer.familyId) { setFab { editing = vm.newPlanned(viewer.familyId, viewer.userId) } }
    val today = LocalDate.now(vm.zone)
    val top = list.filter { it.parentId.isBlank() }
    val open = top.filter { it.status == "PLANNED" && !Finance.isIncomeCat(it.category) }
    val openIncome = top.filter { it.status == "PLANNED" && Finance.isIncomeCat(it.category) }
    val parts = list.filter { it.parentId.isNotBlank() }.groupBy { it.parentId }
    LazyColumn(contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            SectionCard(stringResource(R.string.pl_summary)) {
                KeyValue(stringResource(R.string.pl_total_left), ils(open.sumOf { (it.estimate - it.saved).coerceAtLeast(0.0) }), strong = true)
                val monthly = open.mapNotNull { p -> Finance.monthlySaving(p.estimate, p.saved, runCatching { YearMonth.parse(p.targetMonth) }.getOrNull(), today) }.sum()
                KeyValue(stringResource(R.string.pl_monthly_all), ils(monthly))
                if (openIncome.isNotEmpty()) KeyValue("💰 " + stringResource(R.string.pl_income_expected), ils(openIncome.sumOf { it.estimate }))
                Text(stringResource(R.string.pl_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (top.isEmpty()) item { Text(stringResource(R.string.pl_empty), Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(top, key = { it.id }) { p ->
            val kids = parts[p.id].orEmpty()
            val estimate = maxOf(p.estimate, kids.sumOf { it.estimate })
            val isIncome = Finance.isIncomeCat(p.category)
            val target = runCatching { YearMonth.parse(p.targetMonth) }.getOrNull()
            Card(Modifier.fillMaxWidth().clickable(enabled = !viewer.isChild) { editing = p }.testTag("pl_item")) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text((if (isIncome) "💰 " else "") + p.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        if (!isIncome) Text(stringResource(when (p.priority) { "MUST" -> R.string.pl_must; "DREAM" -> R.string.pl_dream; else -> R.string.pl_want }),
                            style = MaterialTheme.typography.labelMedium, modifier = Modifier.background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
                    }
                    Text(listOfNotNull(catLabel(p.category), target?.let { stringResource(R.string.pl_target, "${it.monthValue}/${it.year}") }).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (isIncome) {
                        if (p.status == "DONE") Text("✓ " + stringResource(R.string.pl_received, ils(p.actual)), style = MaterialTheme.typography.bodyMedium)
                        else {
                            KeyValue(stringResource(R.string.pl_income_estimate), ils(p.estimate))
                            if (!viewer.isChild) Button(onClick = { doneFor = p }) { Text(stringResource(R.string.pl_mark_received)) }
                        }
                    } else if (p.status == "DONE") {
                        val diff = if (estimate > 0) ((p.actual / estimate - 1) * 100).toInt() else 0
                        Text(stringResource(R.string.pl_done_vs, ils(estimate), ils(p.actual), (if (diff > 0) "+" else "") + diff), style = MaterialTheme.typography.bodyMedium)
                    } else {
                        KeyValue(stringResource(R.string.pl_estimate), ils(estimate))
                        if (estimate > 0) {
                            LinearProgressIndicator(progress = { (p.saved / estimate).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                            Text(stringResource(R.string.pl_saved, ils(p.saved)) + (Finance.monthlySaving(estimate, p.saved, target, today)?.let { " · " + stringResource(R.string.pl_monthly, ils(it)) } ?: ""),
                                style = MaterialTheme.typography.bodySmall)
                        }
                        kids.forEach { k -> Text("• ${k.title} — ${ils(k.estimate)}" + if (k.status == "DONE") " ✓ " + ils(k.actual) else "", style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.clickable(enabled = !viewer.isChild) { editing = k }) }
                        if (!viewer.isChild) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = { saveFor = p }) { Text(stringResource(R.string.pl_put_aside)) }
                            OutlinedButton(onClick = { editing = vm.newPlanned(viewer.familyId, viewer.userId, p.id).copy(category = p.category, targetMonth = p.targetMonth) }) { Text(stringResource(R.string.pl_add_part)) }
                            Button(onClick = { doneFor = p }) { Text(stringResource(R.string.pl_mark_done)) }
                        }
                    }
                }
            }
        }
    }
    editing?.let { p -> PlannedDialog(p, onDismiss = { editing = null }, onDelete = { vm.deletePlanned(p); editing = null }) { vm.savePlanned(it); editing = null } }
    doneFor?.let { p -> AmountDialog(stringResource(if (Finance.isIncomeCat(p.category)) R.string.pl_received_q else R.string.pl_actual_q, p.title), (if (p.estimate > 0) p.estimate else 0.0), onDismiss = { doneFor = null }) { v -> vm.markDone(p, v, viewer.userId); doneFor = null } }
    saveFor?.let { p -> AmountDialog(stringResource(R.string.pl_put_aside_q, p.title), 0.0, onDismiss = { saveFor = null }) { v -> vm.addSaving(p, v); saveFor = null } }
}

@Composable
private fun AmountDialog(title: String, initial: Double, onDismiss: () -> Unit, onOk: (Double) -> Unit) {
    var v by remember { mutableStateOf(if (initial > 0) initial.toLong().toString() else "") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = { OutlinedTextField(v, { v = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text("₪") }, singleLine = true,
            textStyle = numStyle(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth().testTag("amount_field")) },
        confirmButton = { TextButton(enabled = parseNum(v) != null, onClick = { onOk(parseNum(v) ?: 0.0) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } })
}

@Composable
private fun PlannedDialog(p: PlannedExpenseEntity, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (PlannedExpenseEntity) -> Unit) {
    var title by remember { mutableStateOf(p.title) }
    var cat by remember { mutableStateOf(p.category) }
    var est by remember { mutableStateOf(if (p.estimate > 0) p.estimate.toLong().toString() else "") }
    var month by remember { mutableStateOf(runCatching { YearMonth.parse(p.targetMonth) }.getOrNull()?.let { "%02d/%d".format(it.monthValue, it.year) } ?: "") }
    var prio by remember { mutableStateOf(p.priority) }
    var note by remember { mutableStateOf(p.note) }
    val isIncome = Finance.isIncomeCat(cat)
    val ideas = if (isIncome) listOf(R.string.pl_idea_refund, R.string.pl_idea_bonus, R.string.pl_idea_sale, R.string.pl_idea_gift)
        else listOf(R.string.pl_idea_reno, R.string.pl_idea_car, R.string.pl_idea_furniture, R.string.pl_idea_lighting, R.string.pl_idea_appliance)
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(if (p.parentId.isBlank()) R.string.pl_edit else R.string.pl_edit_part)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (p.parentId.isBlank()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(!isIncome, { if (isIncome) cat = "home" }, { Text(stringResource(R.string.budget_expense)) })
                    FilterChip(isIncome, { if (!isIncome) cat = "refund" }, { Text(stringResource(R.string.budget_income)) }, modifier = Modifier.testTag("pl_kind_income"))
                }
                OutlinedTextField(title, { title = it }, label = { Text(stringResource(R.string.pl_title)) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("pl_title"))
                if (p.title.isBlank() && p.parentId.isBlank()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ideas.forEach { r -> val t = stringResource(r); TextButton(onClick = { title = t }) { Text(t) } }
                }
                OutlinedTextField(est, { est = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text(stringResource(if (isIncome) R.string.pl_income_estimate else R.string.pl_estimate)) }, singleLine = true,
                    textStyle = numStyle(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(month, { month = it.filter { c -> c.isDigit() || c == '/' }.take(7) }, label = { Text(stringResource(R.string.pl_month_hint)) }, singleLine = true,
                    textStyle = numStyle(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                if (p.parentId.isBlank() && !isIncome) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("MUST" to R.string.pl_must, "WANT" to R.string.pl_want, "DREAM" to R.string.pl_dream).forEach { (k, l) -> FilterChip(prio == k, { prio = k }, { Text(stringResource(l)) }) }
                }
                CategoryPicker(cat, includeSalary = false, income = isIncome) { cat = it }
                OutlinedTextField(note, { note = it }, label = { Text(stringResource(R.string.pl_note)) }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = title.isNotBlank(), onClick = {
                val ym = Regex("(\\d{1,2})/(\\d{4})").find(month)?.let { m -> runCatching { YearMonth.of(m.groupValues[2].toInt(), m.groupValues[1].toInt()) }.getOrNull() }
                onSave(p.copy(title = title.trim(), category = cat, estimate = parseNum(est) ?: 0.0, targetMonth = ym?.toString() ?: "", priority = prio, note = note.trim()))
            }, modifier = Modifier.testTag("pl_save")) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { Row { if (p.title.isNotBlank()) TextButton(onClick = onDelete) { Text(stringResource(R.string.delete)) }; TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } } })
}

// =============================================================================== mortgage
@Composable
private fun MortgageSection(vm: FinanceViewModel, viewer: Viewer, setFab: ((() -> Unit)?) -> Unit) {
    val tracks by remember(viewer.familyId) { vm.tracks(viewer.familyId) }.collectAsState(initial = emptyList())
    val prime by vm.prime.collectAsState()
    val cpi by vm.cpi.collectAsState()
    val err by vm.ratesError.collectAsState()
    var editing by remember { mutableStateOf<MortgageTrackEntity?>(null) }
    var schedule by remember { mutableStateOf<MortgageTrackEntity?>(null) }
    var editRate by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(viewer.familyId) { setFab { editing = vm.newTrack(viewer.familyId, viewer.userId) }; vm.refreshRates() }
    val cur = tracks.map { it to vm.current(it) }
    val known = tracks.all { com.rimon.smartfamily.smart.Mortgage.known(it, prime) }
    val totalPay = cur.sumOf { Finance.payment(it.second) }
    val bills by remember(viewer.familyId) { vm.bills(viewer.familyId) }.collectAsState(initial = emptyList())
    val billTitle = stringResource(R.string.mg_bill_title)
    LazyColumn(contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            SectionCard(stringResource(R.string.mg_rates)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.mg_prime, prime?.let { "%.2f%%".format(it) } ?: "—"), modifier = Modifier.clickable(enabled = !viewer.isChild) { editRate = "prime" })
                        Text(stringResource(R.string.mg_cpi, cpi?.let { "%.1f".format(it) } ?: "—"), modifier = Modifier.clickable(enabled = !viewer.isChild) { editRate = "cpi" })
                    }
                    IconButton(onClick = { vm.refreshRates(force = true) }) { Icon(Icons.Outlined.Refresh, stringResource(R.string.hl_refresh)) }
                }
                Text(stringResource(R.string.mg_rates_src) + if (err.isNotBlank()) " · " + stringResource(R.string.mg_rates_err, err) else "",
                    style = MaterialTheme.typography.labelSmall, color = if (err.isNotBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (tracks.isNotEmpty()) item {
            SectionCard(stringResource(R.string.mg_total)) {
                KeyValue(stringResource(R.string.mg_payment), if (known) ils(totalPay) else "—", strong = true)
                if (!known) Text("⚠️ " + stringResource(R.string.mg_prime_missing), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.clickable(enabled = !viewer.isChild) { editRate = "prime" })
                KeyValue(stringResource(R.string.mg_balance), ils(cur.sumOf { it.second.balance }))
                KeyValue(stringResource(R.string.mg_interest_left), if (known) ils(cur.sumOf { Finance.interestLeft(it.second) }) else "—")
                val months = cur.maxOfOrNull { it.second.months } ?: 0
                val end = LocalDate.now(vm.zone).plusMonths(months.toLong())
                KeyValue(stringResource(R.string.mg_end), "${end.monthValue}/${end.year}")
                Text("✓ " + stringResource(R.string.mg_auto, com.rimon.smartfamily.smart.Mortgage.payDate(tracks, java.time.YearMonth.now()).dayOfMonth), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("mg_auto"))
                if (!viewer.isChild && known && bills.none { com.rimon.smartfamily.smart.Mortgage.isBill(it, billTitle) }) OutlinedButton(onClick = { vm.addMortgageBill(viewer.familyId, viewer.userId, totalPay, tracks.first().payDay) }) { Text(stringResource(R.string.mg_add_bill)) }
            }
        }
        if (tracks.isEmpty()) item { Text(stringResource(R.string.mg_empty), Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(cur, key = { it.first.id }) { (t, c) ->
            Card(Modifier.fillMaxWidth().clickable(enabled = !viewer.isChild) { editing = t }.testTag("mg_track")) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(t.name.ifBlank { stringResource(kindLabel(t.kind)) }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (t.kind == "PRIME" && prime == null) Text("⚠️ " + stringResource(R.string.mg_prime_missing), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.clickable(enabled = !viewer.isChild) { editRate = "prime" })
                    Text(stringResource(kindLabel(t.kind)) + " · " + (if (com.rimon.smartfamily.smart.Mortgage.known(t, prime)) "%.2f%%".format(c.yearlyRate) else "—") + " · " + stringResource(R.string.mg_months_left, c.months) +
                        (runCatching { Finance.lastPayment(LocalDate.parse(t.balanceDate), t.payDay, t.monthsLeft) }.getOrNull()?.let { " (" + stringResource(R.string.mg_until, "${it.monthValue}/${it.year}") + ")" } ?: "") +
                        " · " + stringResource(if (t.method == "EQUAL_PRINCIPAL") R.string.mg_equal_principal else R.string.mg_spitzer), style = MaterialTheme.typography.bodySmall)
                    val ok = com.rimon.smartfamily.smart.Mortgage.known(t, prime)
                    KeyValue(stringResource(R.string.mg_payment), if (ok) ils(Finance.payment(c)) else "—", strong = true)
                    KeyValue(stringResource(R.string.mg_balance), ils(c.balance))
                    KeyValue(stringResource(R.string.mg_interest_left), if (ok) ils(Finance.interestLeft(c)) else "—")
                    TextButton(onClick = { schedule = t }) { Text(stringResource(R.string.mg_schedule)) }
                }
            }
        }
        if (tracks.isNotEmpty() && known) item { PrepayCard(cur.map { it.second }) }
    }
    editing?.let { t -> TrackDialog(t, prime, onDismiss = { editing = null }, onDelete = { vm.deleteTrack(t); editing = null }) { vm.saveTrack(it); editing = null } }
    schedule?.let { t -> ScheduleDialog(vm.current(t)) { schedule = null } }
    editRate?.let { k -> AmountDialog(stringResource(if (k == "prime") R.string.mg_prime_edit else R.string.mg_cpi_edit), (if (k == "prime") prime else cpi) ?: 0.0, onDismiss = { editRate = null }) { v ->
        if (k == "prime") vm.setPrime(v) else vm.setCpi(v); editRate = null } }
}

private fun kindLabel(k: String) = when (k) {
    "PRIME" -> R.string.mg_k_prime; "FIXED_CPI" -> R.string.mg_k_fixed_cpi; "VARIABLE" -> R.string.mg_k_variable; "VARIABLE_CPI" -> R.string.mg_k_variable_cpi; else -> R.string.mg_k_fixed
}

@Composable
private fun PrepayCard(tracks: List<Finance.Track>) {
    var idx by remember { mutableStateOf(0) }
    var amount by remember { mutableStateOf("") }
    var shorten by remember { mutableStateOf(true) }
    SectionCard(stringResource(R.string.mg_prepay)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { tracks.forEachIndexed { i, t -> FilterChip(idx == i, { idx = i }, { Text(t.name.ifBlank { "#${i + 1}" }) }) } }
        OutlinedTextField(amount, { amount = it.filter { c -> c.isDigit() } }, label = { Text(stringResource(R.string.mg_prepay_amount)) }, singleLine = true,
            textStyle = numStyle(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth().testTag("mg_prepay_amount"))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(shorten, { shorten = true }, { Text(stringResource(R.string.mg_shorten)) })
            FilterChip(!shorten, { shorten = false }, { Text(stringResource(R.string.mg_lower)) })
        }
        val t = tracks.getOrNull(idx)
        val a = parseNum(amount) ?: 0.0
        if (t != null && a > 0) {
            val r = Finance.prepay(t, a, shorten)
            KeyValue(stringResource(R.string.mg_new_payment), ils(r.newPayment) + " (" + ils(Finance.payment(t)) + ")")
            KeyValue(stringResource(R.string.mg_new_months), "${r.newMonths} (${t.months})")
            KeyValue(stringResource(R.string.mg_saved_interest), ils(r.interestSaved), strong = true)
            Text(stringResource(R.string.mg_prepay_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ScheduleDialog(t: Finance.Track, onDismiss: () -> Unit) {
    val rows = remember(t) { Finance.schedule(t) }
    val start = LocalDate.now()
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.mg_schedule) + " · " + t.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row { listOf(R.string.mg_s_year, R.string.mg_s_paid, R.string.mg_s_interest, R.string.mg_s_left).forEach { Text(stringResource(it), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium) } }
                rows.chunked(12).forEachIndexed { i, y ->
                    Row {
                        Text("${start.year + i}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Text(ils(y.sumOf { it.payment }), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Text(ils(y.sumOf { it.interest }), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Text(ils(y.last().balanceAfter), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } })
}

@Composable
private fun TrackDialog(t: MortgageTrackEntity, prime: Double?, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (MortgageTrackEntity) -> Unit) {
    var name by remember { mutableStateOf(t.name) }
    var kind by remember { mutableStateOf(t.kind) }
    var bal by remember { mutableStateOf(if (t.balance > 0) t.balance.toLong().toString() else "") }
    var date by remember { mutableStateOf(t.balanceDate) }
    var rate by remember { mutableStateOf(if (t.rate != 0.0) t.rate.toString() else "") }
    var months by remember { mutableStateOf(if (t.monthsLeft > 0) t.monthsLeft.toString() else "") }
    // 2.6.1: the last payment month is typed (as in the bank's report); the number of payments is worked out from it
    var byEnd by remember { mutableStateOf(true) }
    var end by remember { mutableStateOf(runCatching { if (t.monthsLeft > 0) Finance.lastPayment(LocalDate.parse(t.balanceDate), t.payDay, t.monthsLeft).let { "%02d/%d".format(it.monthValue, it.year) } else "" }.getOrDefault("")) }
    var method by remember { mutableStateOf(t.method) }
    var day by remember { mutableStateOf(t.payDay.toString()) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.mg_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.mg_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("mg_name"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("PRIME", "FIXED", "FIXED_CPI", "VARIABLE", "VARIABLE_CPI").forEach { k -> FilterChip(kind == k, { kind = k }, { Text(stringResource(kindLabel(k))) }) }
                }
                OutlinedTextField(bal, { bal = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.mg_balance_on)) }, singleLine = true,
                    textStyle = numStyle(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth().testTag("mg_balance"))
                DateField(stringResource(R.string.mg_balance_date), date, { date = it }, Modifier.fillMaxWidth())
                OutlinedTextField(rate, { rate = it.filter { c -> c.isDigit() || c == '.' || c == '-' } },
                    label = { Text(stringResource(if (kind == "PRIME") R.string.mg_margin else R.string.mg_rate)) }, singleLine = true,
                    supportingText = { if (kind == "PRIME") Text(stringResource(R.string.mg_margin_help, prime?.let { "%.2f".format(it) } ?: "—")) },
                    textStyle = numStyle(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth().testTag("mg_rate"))
                val bd = runCatching { LocalDate.parse(date) }.getOrNull() ?: LocalDate.now()
                val pd = (day.toIntOrNull() ?: 1).coerceIn(1, 28)
                val endYm = Regex("^(\\d{1,2})/(\\d{4})$").find(end.trim())?.let { m -> runCatching { YearMonth.of(m.groupValues[2].toInt(), m.groupValues[1].toInt()) }.getOrNull() }
                if (byEnd) {
                    LaunchedEffect(endYm, bd, pd) { months = endYm?.let { Finance.paymentsUntil(bd, pd, it).takeIf { n -> n > 0 }?.toString() } ?: "" }
                    OutlinedTextField(end, { end = it.filter { c -> c.isDigit() || c == '/' }.take(7) }, label = { Text(stringResource(R.string.mg_end_month)) }, singleLine = true,
                        isError = end.isNotBlank() && months.isBlank(),
                        supportingText = { Text(if (months.isNotBlank()) stringResource(R.string.mg_end_count, months.toInt()) else stringResource(R.string.mg_end_hint)) },
                        textStyle = numStyle(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth().testTag("mg_end"))
                } else {
                    OutlinedTextField(months, { months = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.mg_months)) }, singleLine = true,
                        supportingText = { months.toIntOrNull()?.takeIf { it > 0 }?.let { n -> val l = Finance.lastPayment(bd, pd, n); Text(stringResource(R.string.mg_end_is, "%02d/%d".format(l.monthValue, l.year))) } },
                        textStyle = numStyle(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth().testTag("mg_months"))
                }
                TextButton(onClick = {
                    if (!byEnd) months.toIntOrNull()?.takeIf { it > 0 }?.let { n -> val l = Finance.lastPayment(bd, pd, n); end = "%02d/%d".format(l.monthValue, l.year) }
                    byEnd = !byEnd
                }, modifier = Modifier.testTag("mg_end_toggle")) { Text(stringResource(if (byEnd) R.string.mg_by_count else R.string.mg_by_end)) }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(method == "SPITZER", { method = "SPITZER" }, { Text(stringResource(R.string.mg_spitzer)) })
                    FilterChip(method == "EQUAL_PRINCIPAL", { method = "EQUAL_PRINCIPAL" }, { Text(stringResource(R.string.mg_equal_principal)) })
                }
                OutlinedTextField(day, { day = it.filter(Char::isDigit).take(2) }, label = { Text(stringResource(R.string.mg_payday)) }, singleLine = true,
                    textStyle = numStyle(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                if (kind.endsWith("_CPI")) Text(stringResource(R.string.mg_cpi_note), style = MaterialTheme.typography.labelSmall)
            }
        },
        confirmButton = {
            TextButton(enabled = (parseNum(bal) ?: 0.0) > 0 && (months.toIntOrNull() ?: 0) > 0, onClick = {
                val dateChanged = date != t.balanceDate || bal != t.balance.toLong().toString()
                onSave(t.copy(name = name.trim(), kind = kind, balance = parseNum(bal) ?: 0.0, balanceDate = date, rate = parseNum(rate) ?: 0.0,
                    monthsLeft = months.toIntOrNull() ?: 0, method = method, payDay = (day.toIntOrNull() ?: 1).coerceIn(1, 28),
                    cpiBase = if (kind.endsWith("_CPI") && !dateChanged) t.cpiBase else 0.0))
            }, modifier = Modifier.testTag("mg_save")) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { Row { if (t.name.isNotBlank() || t.balance > 0) TextButton(onClick = onDelete) { Text(stringResource(R.string.delete)) }; TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } } })
}

// =============================================================================== incomes & maaser
@Composable
private fun IncomeSection(vm: FinanceViewModel, viewer: Viewer, setFab: ((() -> Unit)?) -> Unit) {
    val list by remember(viewer.familyId) { vm.incomes(viewer.familyId) }.collectAsState(initial = emptyList())
    val raw by remember(viewer.familyId) { vm.entries(viewer.familyId) }.collectAsState(initial = emptyList())
    val members by remember(viewer.familyId) { vm.members(viewer.familyId) }.collectAsState(initial = emptyList())
    val maaserOn by vm.maaserOn.collectAsState()
    val pct by vm.maaserPercent.collectAsState()
    var editing by remember { mutableStateOf<IncomeSourceEntity?>(null) }
    var arrived by remember { mutableStateOf<IncomeSourceEntity?>(null) }
    LaunchedEffect(viewer.familyId) { setFab { editing = vm.newIncome(viewer.familyId, viewer.userId) } }
    val entries = remember(raw) { raw.filter { it.deletedAt == null }.map { vm.toFinance(it) } }
    val today = LocalDate.now(vm.zone)
    val ym = YearMonth.from(today)
    val names = members.associate { it.userId to it.displayName }
    LazyColumn(contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (list.isEmpty()) item { Text(stringResource(R.string.in_empty), Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(list, key = { it.id }) { i ->
            // 2.7: status by the salary month (Nov salary paid in Dec), and the amount learned from the last 3 months
            val due = Finance.expectedSalaryMonth(today, i.payDay)
            val got = entries.filter { Finance.matchesSource(it, i.title, i.earner) && Finance.salaryMonth(it) == due }.sumOf { it.amount }
            val avg = Finance.sourceAverage(entries, i.title, i.earner, due)
            val payDate = today.withDayOfMonth(i.payDay.coerceIn(1, ym.lengthOfMonth()))
            val late = got == 0.0 && i.active && today.isAfter(payDate.plusDays(2))
            val dueName = salaryMonthName(due)
            Card(Modifier.fillMaxWidth().clickable(enabled = !viewer.isChild) { editing = i }.testTag("in_item")) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(i.title + if (!i.active) " · " + stringResource(R.string.in_inactive) else "", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(listOfNotNull(names[i.earner], stringResource(R.string.in_payday, i.payDay), if (i.gross > 0) stringResource(R.string.in_gross, ils(i.gross)) else null).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall)
                    if (avg != null) KeyValue(stringResource(R.string.in_avg3), ils(avg), strong = true)
                    else if (i.expectedNet > 0) KeyValue(stringResource(R.string.in_expected), ils(i.expectedNet), strong = true)
                    if (i.active) {
                        Text(when { got > 0 -> "✓ " + stringResource(R.string.in_month_arrived, dueName, ils(got)); late -> "⚠️ " + stringResource(R.string.in_month_late, dueName)
                                else -> stringResource(R.string.in_month_waiting, dueName, "${payDate.dayOfMonth}/${payDate.monthValue}") },
                            color = when { got > 0 -> MaterialTheme.colorScheme.tertiary; late -> MaterialTheme.colorScheme.error; else -> MaterialTheme.colorScheme.onSurfaceVariant })
                        if (got == 0.0 && !viewer.isChild) OutlinedButton(onClick = { arrived = i }) { Text(stringResource(R.string.in_mark_arrived)) }
                    } else Text(stringResource(R.string.in_inactive_help), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        // 2.7: this month's income by type — regular vs one-off — and one-offs still expected
        item {
            val thisMonth = entries.filter { it.income && YearMonth.from(it.date) == ym }
            val planned by remember(viewer.familyId) { vm.planned(viewer.familyId) }.collectAsState(initial = emptyList())
            val expected = planned.filter { it.deletedAt == null && it.status == "PLANNED" && it.parentId.isBlank() && Finance.isIncomeCat(it.category) }
            SectionCard(stringResource(R.string.in_by_type)) {
                if (thisMonth.isEmpty()) Text(stringResource(R.string.in_none_month), style = MaterialTheme.typography.bodySmall)
                thisMonth.groupBy { Finance.mainCat(it.category).takeIf { k -> k in Finance.INCOME_KEYS } ?: "income_other" }.entries.sortedByDescending { it.value.sumOf { e -> e.amount } }.forEach { (k, v) ->
                    KeyValue((if (k in Finance.REGULAR_INCOME) "🔁 " else "✨ ") + catLabel(k), ils(v.sumOf { it.amount }))
                }
                Text(stringResource(R.string.in_oneoff_help), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (expected.isNotEmpty()) {
                    HorizontalDivider()
                    Text(stringResource(R.string.in_expected_oneoffs), style = MaterialTheme.typography.labelLarge)
                    expected.sortedBy { it.targetMonth }.forEach { p ->
                        val m = runCatching { YearMonth.parse(p.targetMonth) }.getOrNull()
                        KeyValue("💰 " + p.title + (m?.let { " · ${it.monthValue}/${it.year}" } ?: ""), ils(p.estimate))
                    }
                }
            }
        }
        item {
            val last12 = (11 downTo 0).map { ym.minusMonths(it.toLong()) }
            val vals = last12.map { Finance.total(entries, it, true) }
            val max = (vals.maxOrNull() ?: 1.0).coerceAtLeast(1.0)
            val color = MaterialTheme.colorScheme.tertiary
            SectionCard(stringResource(R.string.in_trend)) {
                Row(Modifier.fillMaxWidth().height(80.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
                    vals.forEach { v -> Canvas(Modifier.weight(1f).height(80.dp)) { val h = (v / max).toFloat() * size.height; drawRect(color, topLeft = Offset(0f, size.height - h), size = Size(size.width, h)) } }
                }
                KeyValue(stringResource(R.string.in_avg12), ils(vals.average()))
            }
        }
        item {
            SectionCard(stringResource(R.string.mz_section)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.mz_on), Modifier.weight(1f))
                    Switch(maaserOn, { vm.setMaaser(it, pct) }, modifier = Modifier.testTag("mz_toggle"))
                }
                if (maaserOn) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(10.0, 20.0).forEach { p -> FilterChip(pct == p, { vm.setMaaser(true, p) }, { Text("${p.toInt()}%") }) }
                    }
                    val yIncome = Finance.yearTotal(entries, today.year, today, true)
                    val yDon = Finance.yearOf(entries, today.year, today, "donations")
                    KeyValue(stringResource(R.string.mz_income), ils(yIncome))
                    KeyValue(stringResource(R.string.mz_due, pct.toInt()), ils(yIncome * pct / 100))
                    KeyValue(stringResource(R.string.mz_given), ils(yDon))
                    val open = Finance.maaserOpen(yIncome, yDon, pct)
                    KeyValue(stringResource(if (open >= 0) R.string.mz_open else R.string.mz_ahead), ils(kotlin.math.abs(open)), strong = true)
                    Text(stringResource(R.string.mz_help), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    editing?.let { i -> IncomeDialog(i, members.filter { it.deletedAt == null && it.role != "CHILD" }.map { it.userId to it.displayName }, onDismiss = { editing = null },
        onDelete = { vm.deleteIncome(i); editing = null }) { vm.saveIncome(it); editing = null } }
    arrived?.let { i ->
        val due = Finance.expectedSalaryMonth(LocalDate.now(vm.zone), i.payDay)
        AmountDialog(stringResource(R.string.in_arrived_q2, i.title, salaryMonthName(due)), Finance.sourceAverage(entries, i.title, i.earner, due) ?: i.expectedNet,
            onDismiss = { arrived = null }) { v -> vm.salaryArrived(i, viewer.userId, v, due); arrived = null } }
}

@Composable
private fun IncomeDialog(i: IncomeSourceEntity, adults: List<Pair<String, String>>, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (IncomeSourceEntity) -> Unit) {
    var title by remember { mutableStateOf(i.title) }
    var earner by remember { mutableStateOf(i.earner) }
    var net by remember { mutableStateOf(if (i.expectedNet > 0) i.expectedNet.toLong().toString() else "") }
    var gross by remember { mutableStateOf(if (i.gross > 0) i.gross.toLong().toString() else "") }
    var day by remember { mutableStateOf(i.payDay.toString()) }
    var active by remember { mutableStateOf(i.active) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.in_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text(stringResource(R.string.in_title)) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("in_title"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { adults.forEach { (id, n) -> FilterChip(earner == id, { earner = if (earner == id) "" else id }, { Text(n) }) } }
                OutlinedTextField(net, { net = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.in_expected_optional)) }, singleLine = true,
                    supportingText = { Text(stringResource(R.string.in_expected_help)) },
                    textStyle = numStyle(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth().testTag("in_net"))
                OutlinedTextField(gross, { gross = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.in_gross_label)) }, singleLine = true,
                    textStyle = numStyle(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(day, { day = it.filter(Char::isDigit).take(2) }, label = { Text(stringResource(R.string.in_payday_label)) }, singleLine = true,
                    textStyle = numStyle(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(active, { active = it }); Spacer(Modifier.width(8.dp))
                    Column { Text(stringResource(R.string.in_active)); Text(stringResource(R.string.in_active_help), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        },
        confirmButton = { TextButton(enabled = title.isNotBlank(), onClick = {
            onSave(i.copy(title = title.trim(), earner = earner, expectedNet = parseNum(net) ?: 0.0, gross = parseNum(gross) ?: 0.0, payDay = (day.toIntOrNull() ?: 10).coerceIn(1, 31), active = active))
        }, modifier = Modifier.testTag("in_save")) { Text(stringResource(R.string.save)) } },
        dismissButton = { Row { if (i.title.isNotBlank()) TextButton(onClick = onDelete) { Text(stringResource(R.string.delete)) }; TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } } })
}

// =============================================================================== cards & rules (this phone)
@Composable
private fun CardsSection(viewer: Viewer, setFab: ((() -> Unit)?) -> Unit) {
    val context = LocalContext.current
    val cards by CardSpend.cards.collectAsState()
    val rules by CardSpend.rules.collectAsState()
    val added by CardSpend.added.collectAsState()
    val statements by CardSpend.statements.collectAsState()
    var editCard by remember { mutableStateOf<Pair<Int, CardInfo>?>(null) }
    var editRule by remember { mutableStateOf<CardRule?>(null) }
    LaunchedEffect(Unit) { CardSpend.load(context); setFab { editCard = -1 to CardInfo(last4 = "") }; CardSpend.refreshDeleted(context) }
    val deleted by CardSpend.deleted.collectAsState()
    val aliases by CardSpend.aliases.collectAsState()
    var editAlias by remember { mutableStateOf<com.rimon.smartfamily.smart.MerchantAlias?>(null) }
    var testing by remember { mutableStateOf(false) }
    val cycles = remember(cards, added, statements, deleted) { CardSpend.cycles() }
    LazyColumn(contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text(stringResource(R.string.cr_private), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (!CardSpend.enabled(context)) item { Text("ℹ️ " + stringResource(R.string.cr_turn_on), style = MaterialTheme.typography.bodyMedium) }
        item { Text(stringResource(R.string.cr_my_cards), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }
        if (cards.isEmpty()) item { Text(stringResource(R.string.cr_no_cards), style = MaterialTheme.typography.bodySmall) }
        items(cycles, key = { "c" + it.card.last4 }) { cy ->
            Card(Modifier.fillMaxWidth().clickable { editCard = cards.indexOf(cy.card) to cy.card }.testTag("cr_card")) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("💳 " + cy.card.name.ifBlank { stringResource(R.string.cr_card) } + " · …" + cy.card.last4, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.cr_cycle, "${cy.from.dayOfMonth}/${cy.from.monthValue}", "${cy.billing.dayOfMonth}/${cy.billing.monthValue}"), style = MaterialTheme.typography.bodySmall)
                    KeyValue(stringResource(R.string.cr_so_far), ils(cy.sum), strong = true)
                    cy.statement?.let { KeyValue(stringResource(R.string.cr_statement), ils(it.amount)) }
                    if (cy.card.limit > 0) {
                        LinearProgressIndicator(progress = { (cy.sum / cy.card.limit).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        Text(stringResource(R.string.cr_limit, ils(cy.card.limit)), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        item { ImportCardFile(viewer.familyId) }
        // 2.8: control over what is read from the messages
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.al_list), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                TextButton(onClick = { editAlias = com.rimon.smartfamily.smart.MerchantAlias(contains = "", name = "") }, modifier = Modifier.testTag("al_add")) { Text("+ " + stringResource(R.string.al_add)) }
            }
            Text(stringResource(R.string.al_list_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = { testing = true }, modifier = Modifier.padding(top = 6.dp).testTag("rt_open")) { Text("🔎 " + stringResource(R.string.rt_title)) }
        }
        items(aliases, key = { "a" + it.id }) { a ->
            Row(Modifier.fillMaxWidth().clickable { editAlias = a }.background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp)).padding(12.dp).testTag("al_row")) {
                Column(Modifier.weight(1f)) {
                    Text(a.name, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.al_when, a.contains) + if (a.category.isNotBlank()) " · " + catLabel(a.category) else "", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.cr_rules), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                TextButton(onClick = { editRule = CardRule() }, modifier = Modifier.testTag("cr_add_rule")) { Text("+ " + stringResource(R.string.cr_add_rule)) }
            }
            Text(stringResource(R.string.cr_rules_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(rules, key = { "r" + it.id }) { r ->
            Row(Modifier.fillMaxWidth().clickable { editRule = r }.background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(when (r.action) { "IGNORE" -> R.string.cr_a_ignore; "ASK" -> R.string.cr_a_ask; else -> R.string.cr_a_auto }), fontWeight = FontWeight.SemiBold)
                    Text(listOfNotNull(r.merchant.takeIf { it.isNotBlank() }, r.last4.takeIf { it.isNotBlank() }?.let { "…$it" },
                        r.maxAmount.takeIf { it > 0 }?.let { stringResource(R.string.cr_upto, ils(it)) },
                        r.category.takeIf { it.isNotBlank() }?.let { catLabel(it) }).joinToString(" · ").ifBlank { stringResource(R.string.cr_any) },
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            val learned = remember(rules) { CardSpend.learned(context) }
            if (learned.isNotEmpty()) Text(stringResource(R.string.cr_learned, learned.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    editAlias?.let { a -> AliasDialog(a, onDismiss = { editAlias = null },
        onDelete = if (aliases.any { it.id == a.id }) ({ CardSpend.saveAliases(context, aliases.filterNot { it.id == a.id }); editAlias = null }) else null) }
    if (testing) RecognitionTestDialog(onDismiss = { testing = false }) { a -> testing = false; editAlias = a }
    editCard?.let { (i, card) -> CardDialog(card, onDismiss = { editCard = null }, onDelete = if (i >= 0) ({ CardSpend.saveCards(context, cards.filterIndexed { j, _ -> j != i }); editCard = null }) else null) { nc ->
        CardSpend.saveCards(context, if (i >= 0) cards.mapIndexed { j, c -> if (j == i) nc else c } else cards + nc); editCard = null } }
    editRule?.let { r -> RuleDialog(r, cards, onDismiss = { editRule = null }, onDelete = if (rules.any { it.id == r.id }) ({ CardSpend.saveRules(context, rules.filterNot { it.id == r.id }); editRule = null }) else null) { nr ->
        CardSpend.saveRules(context, if (rules.any { it.id == nr.id }) rules.map { if (it.id == nr.id) nr else it } else rules + nr); editRule = null } }
}

@Composable
private fun CardDialog(card: CardInfo, onDismiss: () -> Unit, onDelete: (() -> Unit)?, onSave: (CardInfo) -> Unit) {
    var name by remember { mutableStateOf(card.name) }
    var last4 by remember { mutableStateOf(card.last4) }
    var day by remember { mutableStateOf(card.billingDay.toString()) }
    var limit by remember { mutableStateOf(if (card.limit > 0) card.limit.toLong().toString() else "") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.cr_card)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.cr_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(last4, { last4 = it.filter(Char::isDigit).take(4) }, label = { Text(stringResource(R.string.cr_last4)) }, singleLine = true,
                    textStyle = numStyle(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth().testTag("cr_last4"))
                OutlinedTextField(day, { day = it.filter(Char::isDigit).take(2) }, label = { Text(stringResource(R.string.cr_billing_day)) }, singleLine = true,
                    textStyle = numStyle(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(limit, { limit = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.cr_limit_label)) }, singleLine = true,
                    textStyle = numStyle(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(enabled = last4.length == 4, onClick = { onSave(CardInfo(last4, name.trim(), (day.toIntOrNull() ?: 10).coerceIn(1, 31), parseNum(limit) ?: 0.0)) },
            modifier = Modifier.testTag("cr_save")) { Text(stringResource(R.string.save)) } },
        dismissButton = { Row { if (onDelete != null) TextButton(onClick = onDelete) { Text(stringResource(R.string.delete)) }; TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } } })
}

@Composable
private fun RuleDialog(r: CardRule, cards: List<CardInfo>, onDismiss: () -> Unit, onDelete: (() -> Unit)?, onSave: (CardRule) -> Unit) {
    var action by remember { mutableStateOf(r.action) }
    var merchant by remember { mutableStateOf(r.merchant) }
    var last4 by remember { mutableStateOf(r.last4) }
    var max by remember { mutableStateOf(if (r.maxAmount > 0) r.maxAmount.toLong().toString() else "") }
    var cat by remember { mutableStateOf(r.category) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.cr_rule)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("AUTO" to R.string.cr_a_auto, "ASK" to R.string.cr_a_ask, "IGNORE" to R.string.cr_a_ignore).forEach { (k, l) -> FilterChip(action == k, { action = k }, { Text(stringResource(l)) }) }
                }
                OutlinedTextField(merchant, { merchant = it }, label = { Text(stringResource(R.string.cr_merchant)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(last4.isBlank(), { last4 = "" }, { Text(stringResource(R.string.cr_any_card)) })
                    cards.forEach { c -> FilterChip(last4 == c.last4, { last4 = c.last4 }, { Text(c.name.ifBlank { "…" + c.last4 }) }) }
                }
                OutlinedTextField(max, { max = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.cr_max)) }, singleLine = true,
                    textStyle = numStyle(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                if (action == "AUTO") {
                    Text(stringResource(R.string.cr_cat_help), style = MaterialTheme.typography.labelSmall)
                    CategoryPicker(cat.ifBlank { "other" }, includeSalary = false) { cat = it }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(r.copy(action = action, merchant = merchant.trim(), last4 = last4, maxAmount = parseNum(max) ?: 0.0, category = if (action == "AUTO") cat else "")) }) {
            Text(stringResource(R.string.save)) } },
        dismissButton = { Row { if (onDelete != null) TextButton(onClick = onDelete) { Text(stringResource(R.string.delete)) }; TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } } })
}
