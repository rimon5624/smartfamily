package com.rimon.smartfamily.ui.screens

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.GppMaybe
import androidx.compose.material.icons.outlined.Schedule
import com.rimon.smartfamily.ui.components.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.rimon.smartfamily.R
import com.rimon.smartfamily.parcels.ParcelParser
import com.rimon.smartfamily.parcels.ParcelReminders
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Calendar
import java.util.Locale

private val IL: ZoneId = ZoneId.of("Asia/Jerusalem")

/** "מחר 09:00" / "יום ג׳ 18:30" — short and human. */
@Composable
fun whenText(at: Long): String {
    val context = LocalContext.current
    val z = Instant.ofEpochMilli(at).atZone(IL)
    val today = Instant.now().atZone(IL).toLocalDate()
    val time = "%02d:%02d".format(z.hour, z.minute)
    return when (z.toLocalDate()) {
        today -> stringResource(R.string.pc_today_at, time)
        today.plusDays(1) -> stringResource(R.string.pc_tomorrow_at, time)
        else -> z.dayOfWeek.getDisplayName(TextStyle.SHORT, context.resources.configuration.locales[0]) + " " + "%02d/%02d".format(z.dayOfMonth, z.monthValue) + " " + time
    }
}

/** 2.4 the reminder settings (personal to this phone): daily summary at a time on chosen days, and the day before the last pick-up day. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ParcelReminderSettings() {
    val context = LocalContext.current
    var daily by remember { mutableStateOf(ParcelReminders.dailyOn(context)) }
    var minute by remember { mutableStateOf(ParcelReminders.dailyMinute(context)) }
    var days by remember { mutableStateOf(ParcelReminders.dailyDays(context)) }
    var deadline by remember { mutableStateOf(ParcelReminders.deadlineOn(context)) }
    fun save() = ParcelReminders.setDaily(context, daily, minute, days)
    val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("pc_rem_settings")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.pc_rem_daily), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.pc_rem_daily_sub), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(daily, { daily = it; save() }, modifier = Modifier.testTag("pc_rem_daily"))
        }
        if (daily) {
            OutlinedButton(onClick = {
                TimePickerDialog(context, { _, h, m -> minute = h * 60 + m; save() }, minute / 60, minute % 60, DateFormat.is24HourFormat(context)).show()
            }) { Icon(Icons.Outlined.Schedule, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.pc_rem_at, "%02d:%02d".format(minute / 60, minute % 60))) }
            // Sunday first, as in Israel
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(7, 1, 2, 3, 4, 5, 6).forEach { v ->
                    val on = v in days
                    FilterChip(selected = on, onClick = { days = if (on) days - v else days + v; save() },
                        label = { Text(DayOfWeek.of(v).getDisplayName(TextStyle.SHORT, locale)) })
                }
            }
            if (days.isEmpty()) Text(stringResource(R.string.pc_rem_no_days), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        HorizontalDivider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.pc_rem_deadline), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.pc_rem_deadline_sub), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(deadline, { deadline = it; ParcelReminders.setDeadlineOn(context, it) })
        }
        Text(stringResource(R.string.pc_rem_personal), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun ParcelReminderSettingsDialog(onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, icon = { Icon(Icons.Outlined.Alarm, null) },
        title = { Text(stringResource(R.string.pc_rem_settings)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { ParcelReminderSettings() } },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } })
}

/** "Remind me" for one parcel: quick choices, or any date and time; can be cancelled. */
@Composable
fun RemindDialog(current: Long?, onSet: (Long?) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(onDismissRequest = onDismiss, icon = { Icon(Icons.Outlined.Alarm, null) },
        title = { Text(stringResource(R.string.pc_rem_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (current != null) Text(stringResource(R.string.pc_rem_set_for, whenText(current)), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                ParcelReminders.quick().forEach { (k, at) ->
                    OutlinedButton(onClick = { onSet(at) }, modifier = Modifier.fillMaxWidth().testTag("pc_rem_$k")) {
                        Text(stringResource(when (k) { "2h" -> R.string.pc_rem_2h; "tonight" -> R.string.pc_rem_tonight; else -> R.string.pc_rem_tomorrow }) + " · " + whenText(at))
                    }
                }
                OutlinedButton(onClick = {
                    val cal = Calendar.getInstance()
                    DatePickerDialog(context, { _, y, mo, d ->
                        TimePickerDialog(context, { _, h, mi ->
                            val at = java.time.LocalDateTime.of(y, mo + 1, d, h, mi).atZone(IL).toInstant().toEpochMilli()
                            if (at > System.currentTimeMillis()) onSet(at)
                        }, 9, 0, DateFormat.is24HourFormat(context)).show()
                    }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).apply { datePicker.minDate = System.currentTimeMillis() - 1000 }.show()
                }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.CalendarMonth, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.pc_rem_pick))
                }
            }
        },
        confirmButton = { if (current != null) TextButton(onClick = { onSet(null) }) { Text(stringResource(R.string.pc_rem_cancel)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } })
}

/**
 * The message as it arrived. Links are shown as plain, non-clickable text (underlined in grey so they stand out);
 * each one can only be opened through the safety screen.
 */
@Composable
fun OriginalMessageDialog(text: String, sender: String?, onSafeOpen: (String) -> Unit, onDismiss: () -> Unit, onSample: (() -> Unit)? = null, showLinks: Boolean = true) {
    val links = remember(text) { ParcelParser.urlRegex.findAll(text).map { it.value.trimEnd('.', ',', ')', '!', '?') }.filter { it.contains('.') }.distinct().toList() }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val shown = remember(text, muted) {
        buildAnnotatedString {
            var i = 0
            ParcelParser.urlRegex.findAll(text).forEach { m ->
                append(text.substring(i, m.range.first))
                withStyle(SpanStyle(color = muted, fontFamily = FontFamily.Monospace)) { append(m.value) }
                i = m.range.last + 1
            }
            append(text.substring(i))
        }
    }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pc_original)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!sender.isNullOrBlank()) Text(stringResource(R.string.pc_original_from, sender), style = MaterialTheme.typography.labelMedium, color = muted)
                SelectionContainer {
                    Text(shown, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(12.dp)).padding(12.dp).testTag("pc_original_text"))
                }
                if (showLinks && links.isNotEmpty()) {
                    Text(stringResource(R.string.pc_original_links), style = MaterialTheme.typography.bodySmall, color = muted)
                    links.forEach { l ->
                        OutlinedButton(onClick = { onSafeOpen(l) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Outlined.GppMaybe, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.pc_safe_open, com.rimon.smartfamily.parcels.LinkGuard.hostOf(l).ifBlank { l.take(30) }), maxLines = 1)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        dismissButton = { if (onSample != null) TextButton(onClick = onSample, modifier = Modifier.testTag("pc_sample")) { Text(stringResource(R.string.pc_sample)) } })
}

/** 2.5: shows exactly what will be sent (personal details removed) before sending a sample. */
@Composable
fun SampleDialog(text: String, sender: String, result: Boolean?, onSend: () -> Unit, onDismiss: () -> Unit) {
    val anon = remember(text, sender) { com.rimon.smartfamily.parcels.ParcelInbox.anonymize(text, sender) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pc_sample_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.pc_sample_body), style = MaterialTheme.typography.bodySmall)
                Text(anon, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(12.dp)).padding(12.dp).testTag("pc_sample_text"))
                when (result) {
                    true -> Text(stringResource(R.string.pc_sample_sent), color = MaterialTheme.colorScheme.tertiary)
                    false -> Text(stringResource(R.string.pc_sample_failed), color = MaterialTheme.colorScheme.error)
                    null -> {}
                }
            }
        },
        confirmButton = { if (result != true) TextButton(onClick = onSend) { Text(stringResource(R.string.pc_sample_send)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } })
}
