@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.rimon.smartfamily.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.rimon.smartfamily.ui.components.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.rimon.smartfamily.smart.CardSpend
import com.rimon.smartfamily.smart.MerchantAlias
import com.rimon.smartfamily.ui.Undo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** 2.8 "when the message says … → call it …", from a charge, a budget entry, or the list of fixed names. */
@Composable
fun AliasDialog(a: MerchantAlias, onDismiss: () -> Unit, onDelete: (() -> Unit)? = null) {
    val context = LocalContext.current.applicationContext
    var contains by remember { mutableStateOf(a.contains) }
    var name by remember { mutableStateOf(a.name) }
    var withCat by remember { mutableStateOf(a.category.isNotBlank()) }
    var cat by remember { mutableStateOf(a.category.ifBlank { "other" }) }
    var existing by remember { mutableStateOf(true) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.al_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("al_dialog"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(contains, { contains = it }, label = { Text(stringResource(R.string.al_contains)) }, supportingText = { Text(stringResource(R.string.al_contains_help)) },
                    modifier = Modifier.fillMaxWidth().testTag("al_contains"))
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.al_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("al_name"))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Switch(withCat, { withCat = it }); Text(stringResource(R.string.al_with_cat), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                }
                if (withCat) CategoryPicker(cat, includeSalary = false) { cat = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(existing, { existing = it }); Text(stringResource(R.string.al_existing), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = contains.trim().length >= 2 && name.isNotBlank(), onClick = {
                val n = a.copy(contains = contains.trim(), name = name.trim(), category = if (withCat) cat else "")
                val all = existing
                val before = CardSpend.aliases.value
                // not tied to this dialog: it closes right away
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    val changed = CardSpend.addAlias(context, n, all)
                    Undo.offer(R.string.al_saved) {
                        CardSpend.saveAliases(context, before)
                        val db = (context as com.rimon.smartfamily.SmartFamilyApp).container.db
                        changed.forEach { e -> db.budgetEntrys().upsert(e.copy(updatedAt = System.currentTimeMillis(), dirty = true)) }
                    }
                }
                onDismiss()
            }, modifier = Modifier.testTag("al_save")) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { Row { if (onDelete != null) TextButton(onClick = onDelete) { Text(stringResource(R.string.delete)) }; TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } } })
}

/** 2.8 "check the recognition": paste a message and see what the app understands, and why. */
@Composable
fun RecognitionTestDialog(onDismiss: () -> Unit, onFix: (MerchantAlias) -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    val r = remember(text) { if (text.isBlank()) null else CardSpend.read(context, text) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.rt_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("rt_dialog"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(text, { text = it }, label = { Text(stringResource(R.string.rt_paste)) }, minLines = 3, maxLines = 7, modifier = Modifier.fillMaxWidth().testTag("rt_text"))
                if (text.isNotBlank() && r == null) Text(stringResource(R.string.rt_nothing), color = MaterialTheme.colorScheme.error)
                r?.let { x ->
                    val ch = x.charge
                    @Composable fun line(k: Int, v: String) { Row { Text(stringResource(k), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text(v, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1.4f)) } }
                    line(R.string.rt_kind, stringResource(when (ch.kind) { "INCOME" -> R.string.cs_income; "REFUND" -> R.string.cs_refund; "STATEMENT" -> R.string.rt_statement; else -> R.string.rt_charge }))
                    line(R.string.rt_amount, CardSpend.format(ch))
                    if (ch.kind == "CHARGE" || ch.kind == "REFUND") {
                        line(R.string.rt_merchant, ch.merchant.ifBlank { stringResource(R.string.cs_unknown_merchant) })
                        if (ch.raw.isNotBlank() && ch.raw != ch.merchant) line(R.string.rt_raw, ch.raw)
                        line(R.string.cs_category, catLabel(ch.category))
                    }
                    if (ch.last4.isNotBlank()) line(R.string.cr_card, "…" + ch.last4)
                    if (ch.installments > 1) line(R.string.rt_installments, "${ch.installment}/${ch.installments}")
                    HorizontalDivider()
                    x.alias?.let { Text("✏️ " + stringResource(R.string.rt_by_alias, it.contains, it.name), style = MaterialTheme.typography.bodySmall) }
                    if (ch.kind == "CHARGE" || ch.kind == "REFUND") {
                        Text(when {
                            !x.mine -> stringResource(R.string.rt_not_mine)
                            x.rule?.action == "AUTO" -> stringResource(R.string.rt_auto)
                            x.rule?.action == "IGNORE" -> stringResource(R.string.rt_ignore)
                            else -> stringResource(R.string.rt_ask)
                        }, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { onFix(x.alias ?: MerchantAlias(contains = ch.raw.ifBlank { ch.merchant }, name = "")) }, modifier = Modifier.testTag("rt_fix")) { Text("✏️ " + stringResource(R.string.al_button)) }
                    }
                }
                Text(stringResource(R.string.rt_help), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } })
}
