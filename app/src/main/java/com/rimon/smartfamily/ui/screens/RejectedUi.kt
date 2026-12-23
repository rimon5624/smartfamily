package com.rimon.smartfamily.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.rimon.smartfamily.ui.components.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rimon.smartfamily.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One rejected item as the list shows it. */
data class RejectedRow(val id: String, val title: String, val subtitle: String, val text: String, val sender: String?, val at: Long, val byRule: Boolean = false)

/**
 * 2.6 "Rejected": what was turned away in the last 60 days, with the original message — put it back with one tap,
 * delete it for good, or empty the list.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RejectedListDialog(rows: List<RejectedRow>, onRestore: (String) -> Unit, onForget: (String) -> Unit, onClear: () -> Unit, onDismiss: () -> Unit, canForget: Boolean = true) {
    var open by remember { mutableStateOf<RejectedRow?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    val fmt = remember { SimpleDateFormat("d/M HH:mm", Locale.getDefault()) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rj_title, rows.size)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("rejected_list"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.rj_sub), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (rows.isEmpty()) Text(stringResource(R.string.rj_empty), style = MaterialTheme.typography.bodyMedium)
                rows.forEach { r ->
                    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(12.dp)).padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(r.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(r.subtitle.takeIf { it.isNotBlank() }, stringResource(if (r.byRule) R.string.rj_by_rule else R.string.rj_by_you, fmt.format(Date(r.at))))
                            .joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = { onRestore(r.id) }, modifier = Modifier.testTag("rj_restore")) { Text(stringResource(R.string.rj_restore)) }
                            if (r.text.isNotBlank()) TextButton(onClick = { open = r }) { Text(stringResource(R.string.pc_original)) }
                            if (canForget) TextButton(onClick = { onForget(r.id) }) { Text(stringResource(R.string.rj_forget)) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        dismissButton = { if (rows.isNotEmpty() && canForget) TextButton(onClick = { confirmClear = true }) { Text(stringResource(R.string.rj_clear)) } })
    open?.let { r ->
        AlertDialog(onDismissRequest = { open = null }, title = { Text(stringResource(R.string.pc_original)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (!r.sender.isNullOrBlank()) Text(stringResource(R.string.pc_original_from, r.sender), style = MaterialTheme.typography.labelMedium)
                    // links are plain text here — they never open from this list
                    Text(r.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(12.dp)).padding(12.dp))
                }
            }, confirmButton = { TextButton(onClick = { open = null }) { Text(stringResource(R.string.close)) } })
    }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, title = { Text(stringResource(R.string.rj_clear)) },
        text = { Text(stringResource(R.string.rj_clear_q, rows.size)) },
        confirmButton = { TextButton(onClick = { onClear(); confirmClear = false }) { Text(stringResource(R.string.rj_clear)) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } })
}
