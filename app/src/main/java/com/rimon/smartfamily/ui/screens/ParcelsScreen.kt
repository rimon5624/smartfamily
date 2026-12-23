package com.rimon.smartfamily.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.AlarmOn
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.GppBad
import androidx.compose.material.icons.outlined.GppMaybe
import androidx.compose.material.icons.outlined.Inventory
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Navigation
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VerifiedUser
import com.rimon.smartfamily.ui.components.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.oned.Code128Writer
import com.rimon.smartfamily.R
import com.rimon.smartfamily.data.db.MemberEntity
import com.rimon.smartfamily.data.db.ParcelEntity
import com.rimon.smartfamily.parcels.LinkGuard
import com.rimon.smartfamily.parcels.ParcelDetails
import com.rimon.smartfamily.parcels.ParcelInbox
import com.rimon.smartfamily.parcels.ParcelNotificationListener
import com.rimon.smartfamily.parcels.ParcelParser
import com.rimon.smartfamily.parcels.ParcelReminders
import com.rimon.smartfamily.parcels.ReviewItem
import com.rimon.smartfamily.ui.ParcelsViewModel
import com.rimon.smartfamily.ui.ShownParcel
import com.rimon.smartfamily.ui.components.HelpButton
import com.rimon.smartfamily.ui.components.SfTopAppBar

/** Carrier names (generic marks, no company logos). */
@Composable
private fun carrierName(k: String): String = when (k) {
    "israel_post" -> stringResource(R.string.pc_c_post); "ups" -> "UPS"; "dhl" -> "DHL"; "fedex" -> "FedEx"
    "amazon" -> "Amazon"; "aliexpress" -> "AliExpress"
    "cheetah" -> stringResource(R.string.pc_c_cheetah); "hfd" -> "HFD"; "boxit" -> stringResource(R.string.pc_c_boxit); "zigzag" -> stringResource(R.string.pc_c_zigzag)
    "orian" -> stringResource(R.string.pc_c_orian); "ydm" -> "YDM"; "katz" -> stringResource(R.string.pc_c_katz); "sosna" -> stringResource(R.string.pc_c_sosna)
    "doar_shlichim" -> stringResource(R.string.pc_c_doar_shlichim); "tamnon" -> stringResource(R.string.pc_c_tamnon); "mirage" -> stringResource(R.string.pc_c_mirage)
    "exelot" -> "Exelot"; "collectplus" -> "CollectPlus"; "yellow" -> "Yellow Box"
    else -> stringResource(R.string.pc_c_other)
}

/** Carriers offered when adding a parcel by hand. */
@Composable
private fun carrierChoices(): List<Pair<String, String>> = listOf("israel_post", "cheetah", "hfd", "boxit", "zigzag", "orian", "ydm", "katz", "sosna",
    "doar_shlichim", "tamnon", "mirage", "exelot", "collectplus", "yellow", "ups", "dhl", "fedex", "amazon", "aliexpress", "").map { it to carrierName(it) }

private fun copy(c: Context, label: String, v: String) {
    (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(label, v))
    android.widget.Toast.makeText(c, c.getString(R.string.pc_copied, v), android.widget.Toast.LENGTH_SHORT).show()
}

/**
 * 2.3 parcels waiting for pick-up, shared with the whole family. Messages we were not sure about wait in "To check";
 * links never open directly — they go through a safety screen first.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParcelsScreen(vm: ParcelsViewModel, viewer: Viewer, onBack: () -> Unit, onSetup: () -> Unit) {
    val context = LocalContext.current
    val list by remember(viewer.familyId) { vm.parcels(viewer.familyId) }.collectAsState(initial = null)
    val members by remember(viewer.familyId) { vm.members(viewer.familyId) }.collectAsState(initial = emptyList())
    val review by vm.review.collectAsState()
    val gate by vm.gate.collectAsState()
    var editing by remember { mutableStateOf<ShownParcel?>(null) }
    var adding by remember { mutableStateOf(false) }
    var pasting by remember { mutableStateOf(false) }
    var showDone by remember { mutableStateOf(false) }
    var showRejected by remember { mutableStateOf(false) }
    val rejected by vm.rejected.collectAsState()
    LaunchedEffect(Unit) { vm.loadRejected() }
    var remSettings by remember { mutableStateOf(false) }
    var reminding by remember { mutableStateOf<ShownParcel?>(null) }
    var remTick by remember { mutableIntStateOf(0) }
    var sort by remember { mutableStateOf(ParcelInbox.sortMode(context)) }
    var original by remember { mutableStateOf<Triple<String, String?, String>?>(null) }   // text, sender, family-context text for the gate
    val captureOn = ParcelInbox.smsOn(context) || ParcelNotificationListener.enabled(context)
    fun name(u: String) = members.firstOrNull { it.userId == u }?.displayName?.ifBlank { null } ?: if (u == viewer.userId) context.getString(R.string.pc_me) else "?"

    Scaffold(contentWindowInsets = com.rimon.smartfamily.ui.components.screenInsets(), 
        topBar = {
            SfTopAppBar(
                title = { Text(stringResource(R.string.pc_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) } },
                actions = {
                    IconButton(onClick = { remSettings = true }, modifier = Modifier.testTag("pc_rem_open")) { Icon(Icons.Outlined.Alarm, stringResource(R.string.pc_rem_settings)) }
                    IconButton(onClick = { pasting = true }) { Icon(Icons.Outlined.ContentPaste, stringResource(R.string.pc_paste)) }
                    IconButton(onClick = onSetup, modifier = Modifier.testTag("pc_setup")) { Icon(Icons.Outlined.Settings, stringResource(R.string.pc_setup_title)) }
                    HelpButton(R.string.help_parcels)
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { adding = true }, icon = { Icon(Icons.Outlined.Add, null) }, text = { Text(stringResource(R.string.pc_add)) },
                modifier = Modifier.testTag("pc_add"))
        },
    ) { inner ->
        val waiting = list.orEmpty().filter { it.e.status != "COLLECTED" }.let { l ->
            when (sort) {
                "OLD" -> l.sortedBy { it.e.arrivedAt }
                "DEADLINE" -> l.sortedWith(compareBy<ShownParcel> { it.d?.deadlineAt ?: Long.MAX_VALUE }.thenByDescending { it.e.arrivedAt })
                else -> l.sortedByDescending { it.e.arrivedAt }
            }
        }
        val done = list.orEmpty().filter { it.e.status == "COLLECTED" }.sortedByDescending { it.e.collectedAt ?: it.e.updatedAt }
        val myReview = review.filter { it.familyId.isBlank() || it.familyId == viewer.familyId }.sortedByDescending { it.at }
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = inner.calculateTopPadding() + 8.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.testTag("pc_list"),
        ) {
            if (!captureOn) item {
                Card(Modifier.fillMaxWidth().clickable(onClick = onSetup), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("✨", fontSize = 26.sp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.pc_setup_card_title), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.pc_setup_card_body), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (myReview.isNotEmpty()) {
                item { SectionHeader(stringResource(R.string.pc_review_title, myReview.size), stringResource(R.string.pc_review_sub)) }
                items(myReview, key = { "r" + it.id }) { r -> ReviewCard(r, onAdd = { vm.approve(r) }, onDismiss = { vm.dismiss(r) }, onLink = { vm.openGate(r.details.link, r.text) },
                    onOriginal = { original = Triple(r.text, r.sender, r.text) }) }
            }
            if (list != null && waiting.isEmpty() && myReview.isEmpty()) item { EmptyParcels() }
            if (waiting.isNotEmpty()) item { SectionHeader(stringResource(R.string.pc_waiting, waiting.size), null) }
            if (waiting.size > 1) item {
                Row(Modifier.horizontalScroll(rememberScrollState()).testTag("pc_sort"), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Outlined.Sort, stringResource(R.string.pc_sort), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    listOf("NEW" to R.string.pc_sort_new, "OLD" to R.string.pc_sort_old, "DEADLINE" to R.string.pc_sort_deadline).forEach { (k, label) ->
                        FilterChip(selected = sort == k, onClick = { sort = k; ParcelInbox.setSortMode(context, k) }, label = { Text(stringResource(label)) })
                    }
                }
            }
            items(waiting, key = { it.e.id }) { p ->
                ParcelCard(p, viewer, ::name,
                    onClaim = { vm.claim(p.e) }, onUnclaim = { vm.unclaim(p.e) }, onCollected = { vm.collected(p.e) },
                    onEdit = { editing = p }, onDelete = { vm.delete(p.e) }, onLink = { vm.openGate(p.d?.link.orEmpty(), p.d?.original.orEmpty()) },
                    remindAt = remTick.let { ParcelReminders.remindAt(context, p.e.id) }, onRemind = { reminding = p },
                    onOriginal = { p.d?.original?.takeIf { it.isNotBlank() }?.let { original = Triple(it, null, it) } })
            }
            if (done.isNotEmpty()) item {
                Row(Modifier.fillMaxWidth().clickable { showDone = !showDone }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.pc_done, done.size), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Icon(if (showDone) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                }
            }
            if (showDone) items(done.take(30), key = { it.e.id }) { p -> DoneRow(p, ::name, onReopen = { vm.reopen(p.e) }, onDelete = { vm.delete(p.e) }) }
            // 2.6: what was turned away — never lost by one wrong tap
            if (rejected.isNotEmpty()) item {
                TextButton(onClick = { showRejected = true }, modifier = Modifier.testTag("pc_rejected")) { Text("🗂 " + stringResource(R.string.rj_title, rejected.size)) }
            }
        }
    }

    if (adding || editing != null) ParcelEditDialog(editing, onDismiss = { adding = false; editing = null }) { d ->
        vm.saveManual(viewer.familyId, editing?.e, d); adding = false; editing = null
    }
    if (pasting) PasteDialog(vm, viewer.familyId, onDismiss = { pasting = false; vm.clearPaste() })
    if (showRejected) RejectedListDialog(
        rejected.filter { it.familyId.isBlank() || it.familyId == viewer.familyId }.map { r ->
            RejectedRow(r.id, r.details.store.ifBlank { r.details.place }.ifBlank { r.text.take(60) }, listOf(sourceName(r.source), r.sender).filter { it.isNotBlank() }.joinToString(" · "),
                r.text, r.sender, r.rejectedAt ?: r.at)
        },
        onRestore = { id -> rejected.firstOrNull { it.id == id }?.let { vm.restore(it) } },
        onForget = { id -> rejected.firstOrNull { it.id == id }?.let { vm.forget(it) } },
        onClear = { vm.clearRejected() }, onDismiss = { showRejected = false })
    if (remSettings) ParcelReminderSettingsDialog { remSettings = false }
    reminding?.let { p ->
        RemindDialog(ParcelReminders.remindAt(context, p.e.id), onSet = { at -> ParcelReminders.setRemind(context, p.e.id, at); remTick++; reminding = null }, onDismiss = { reminding = null })
    }
    var sampling by remember { mutableStateOf<Pair<String, String>?>(null) }
    val sampleResult by vm.sampleResult.collectAsState()
    original?.let { (text, sender, ctxText) -> OriginalMessageDialog(text, sender, onSafeOpen = { vm.openGate(it, ctxText) }, onDismiss = { original = null },
        onSample = { vm.sampleResult.value = null; sampling = text to sender.orEmpty(); original = null }) }
    sampling?.let { (text, sender) -> SampleDialog(text, sender, sampleResult, onSend = { vm.sendSample(text, sender) }, onDismiss = { sampling = null }) }
    gate?.let { (url, res) -> LinkGateDialog(url, res, onTrust = { vm.trust(it) }, onClose = { vm.closeGate() }) }
}

@Composable
private fun SectionHeader(title: String, sub: String?) {
    Column(Modifier.padding(top = 4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun EmptyParcels() {
    Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(84.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Inventory, null, Modifier.size(42.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Text(stringResource(R.string.pc_empty_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.pc_empty_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ParcelCard(
    p: ShownParcel, viewer: Viewer, name: (String) -> String,
    onClaim: () -> Unit, onUnclaim: () -> Unit, onCollected: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit, onLink: () -> Unit,
    remindAt: Long?, onRemind: () -> Unit, onOriginal: () -> Unit,
) {
    val context = LocalContext.current
    val d = p.d ?: ParcelDetails()
    var menu by remember { mutableStateOf(false) }
    var barcode by remember { mutableStateOf(false) }
    val claimed = p.e.status == "CLAIMED"
    val age = if (System.currentTimeMillis() - p.e.arrivedAt < 60_000) stringResource(R.string.pc_now)
        else DateUtils.getRelativeTimeSpanString(p.e.arrivedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
    Card(Modifier.fillMaxWidth().testTag("pc_card"), shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                    Text(if (d.carrier == "israel_post") "✉️" else "📦", fontSize = 22.sp)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(d.store.ifBlank { carrierName(d.carrier) }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOf(if (d.store.isNotBlank()) carrierName(d.carrier) else null, age).filterNotNull().joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, null) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.chat_edit)) }, onClick = { menu = false; onEdit() })
                        if (!viewer.isChild) DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, onClick = { menu = false; onDelete() })
                    }
                }
            }
            if (claimed) Text("🚶 " + stringResource(R.string.pc_on_the_way, name(p.e.claimedBy)), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 6.dp))
            if (d.place.isNotBlank() || d.address.isNotBlank()) Row(verticalAlignment = Alignment.Top) {
                Text("📍", fontSize = 16.sp); Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    if (d.place.isNotBlank()) Text(d.place, style = MaterialTheme.typography.bodyLarge)
                    if (d.address.isNotBlank()) Text(d.address, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (d.code.isNotBlank()) Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(14.dp))
                .clickable { copy(context, "code", d.code) }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.pc_code), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text(d.code, style = MaterialTheme.typography.headlineMedium, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer, letterSpacing = 3.sp)
                }
                IconButton(onClick = { barcode = !barcode }) { Icon(Icons.Outlined.QrCode2, stringResource(R.string.pc_barcode)) }
                Icon(Icons.Outlined.ContentCopy, stringResource(R.string.copy), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            AnimatedVisibility(barcode && d.code.isNotBlank()) { Barcode(d.code) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (d.recipient.isNotBlank()) AssistChip(onClick = {}, label = { Text("👤 " + d.recipient) })
                if (d.tracking.isNotBlank()) AssistChip(onClick = { copy(context, "tracking", d.tracking) }, label = { Text(d.tracking, fontFamily = FontFamily.Monospace) },
                    trailingIcon = { Icon(Icons.Outlined.ContentCopy, null, Modifier.size(14.dp)) })
                if (d.deadline.isNotBlank()) {
                    val lastDay = d.deadlineAt != null && d.deadlineAt - System.currentTimeMillis() in 0..86_400_000L
                    val over = d.deadlineAt != null && d.deadlineAt < System.currentTimeMillis()
                    AssistChip(onClick = {}, label = { Text("⏳ " + stringResource(when { over -> R.string.pc_deadline_passed; lastDay -> R.string.pc_deadline_last; else -> R.string.pc_until }, d.deadline),
                        color = if (lastDay || over) MaterialTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified, fontWeight = if (lastDay) FontWeight.SemiBold else null) })
                }
                AssistChip(onClick = onRemind, modifier = Modifier.testTag("pc_remind"),
                    label = { Text(if (remindAt != null) whenText(remindAt) else stringResource(R.string.pc_rem_me)) },
                    leadingIcon = { Icon(if (remindAt != null) Icons.Outlined.AlarmOn else Icons.Outlined.Alarm, null, Modifier.size(16.dp)) })
                if (d.original.isNotBlank()) AssistChip(onClick = onOriginal, modifier = Modifier.testTag("pc_original"),
                    label = { Text(stringResource(R.string.pc_original)) }, leadingIcon = { Icon(Icons.Outlined.Sms, null, Modifier.size(16.dp)) })
                if (d.link.isNotBlank()) AssistChip(onClick = onLink, label = { Text(stringResource(R.string.pc_link)) },
                    leadingIcon = { Icon(if (p.e.linkVerdict == "SAFE") Icons.Outlined.VerifiedUser else Icons.Outlined.GppMaybe, null, Modifier.size(16.dp)) })
            }
            // 2.4.1: secondary actions share one row equally; "Collected" is the main action, full width on its own row —
            // nothing is squeezed with a large font / display size (Samsung)
            val canNav = d.place.isNotBlank() || d.address.isNotBlank() || d.lat != null
            val claimAction = !claimed || p.e.claimedBy == viewer.userId
            if (canNav || claimAction) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (canNav) OutlinedButton(onClick = {
                    val q = if (d.lat != null && d.lng != null) "${d.lat},${d.lng}" else Uri.encode(listOf(d.place, d.address).filter { it.isNotBlank() }.joinToString(", "))
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$q")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }, modifier = Modifier.weight(1f).heightIn(min = 48.dp), contentPadding = TightPad) { BtnLabel(Icons.Outlined.Navigation, stringResource(R.string.pc_navigate)) }
                if (!claimed) OutlinedButton(onClick = onClaim, modifier = Modifier.weight(1f).heightIn(min = 48.dp), contentPadding = TightPad) {
                    BtnLabel(Icons.Outlined.DirectionsWalk, stringResource(R.string.pc_claim))
                }
                else if (claimAction) OutlinedButton(onClick = onUnclaim, modifier = Modifier.weight(1f).heightIn(min = 48.dp), contentPadding = TightPad) { BtnLabel(null, stringResource(R.string.pc_unclaim)) }
            }
            Button(onClick = onCollected, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("pc_collected")) {
                BtnLabel(Icons.Outlined.CheckCircle, stringResource(R.string.pc_collected), big = true)
            }
        }
    }
}

private val TightPad = PaddingValues(horizontal = 12.dp, vertical = 8.dp)

/** A button label that never cuts a word: icon + text, centred, wraps to a second line when there is no room. */
@Composable
private fun BtnLabel(icon: androidx.compose.ui.graphics.vector.ImageVector?, text: String, big: Boolean = false) {
    if (icon != null) { Icon(icon, null, Modifier.size(if (big) 20.dp else 18.dp)); Spacer(Modifier.width(6.dp)) }
    Text(text, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        style = if (big) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge)
}

@Composable
private fun Barcode(code: String) {
    val bmp = remember(code) {
        runCatching {
            val m = Code128Writer().encode(code, BarcodeFormat.CODE_128, 900, 220)
            Bitmap.createBitmap(m.width, m.height, Bitmap.Config.RGB_565).also { b ->
                for (x in 0 until m.width) for (y in 0 until m.height) b.setPixel(x, y, if (m[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
            }
        }.getOrNull()
    }
    if (bmp != null) Box(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(12.dp)).padding(12.dp), contentAlignment = Alignment.Center) {
        Image(bmp.asImageBitmap(), code, Modifier.fillMaxWidth().height(90.dp))
    }
}

@Composable
private fun DoneRow(p: ShownParcel, name: (String) -> String, onReopen: () -> Unit, onDelete: () -> Unit) {
    val d = p.d ?: ParcelDetails()
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(14.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("✅", fontSize = 18.sp); Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(d.store.ifBlank { d.place.ifBlank { carrierName(d.carrier) } }, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.pc_collected_by, name(p.e.collectedBy),
                DateUtils.getRelativeTimeSpanString(p.e.collectedAt ?: p.e.updatedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, null) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.pc_reopen)) }, onClick = { menu = false; onReopen() })
                DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, onClick = { menu = false; onDelete() })
            }
        }
    }
}

@Composable
private fun ReviewCard(r: ReviewItem, onAdd: () -> Unit, onDismiss: () -> Unit, onLink: () -> Unit, onOriginal: () -> Unit) {
    val danger = r.verdict == LinkGuard.Verdict.DANGER.name
    var more by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().testTag("pc_review"), shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = if (danger) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(if (danger) Icons.Outlined.GppBad else Icons.Outlined.GppMaybe, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(if (danger) R.string.pc_r_danger else R.string.pc_r_unsure), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            Text(stringResource(R.string.pc_r_from, sourceName(r.source), r.sender.ifBlank { "—" }), style = MaterialTheme.typography.bodySmall)
            reasonLines(r.reasons, r.bySafeBrowsing).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            FoundDetails(r.details)
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f), RoundedCornerShape(10.dp)).clickable { more = !more }.padding(10.dp)) {
                Text(stringResource(R.string.pc_original), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(r.text, style = MaterialTheme.typography.bodyMedium, maxLines = if (more) 30 else 3, overflow = TextOverflow.Ellipsis)
                if (more) TextButton(onClick = onOriginal, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.pc_original_full)) }
            }
            if (danger) Text(stringResource(R.string.pc_r_danger_tip), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (danger) {
                    Button(onClick = onDismiss, modifier = Modifier.weight(1f).heightIn(min = 48.dp), contentPadding = TightPad) { BtnLabel(null, stringResource(R.string.pc_r_delete)) }
                    OutlinedButton(onClick = onAdd, modifier = Modifier.weight(1f).heightIn(min = 48.dp), contentPadding = TightPad) { BtnLabel(null, stringResource(R.string.pc_r_add_no_link)) }
                } else {
                    Button(onClick = onAdd, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("pc_review_add"), contentPadding = TightPad) { BtnLabel(null, stringResource(R.string.pc_r_add)) }
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f).heightIn(min = 48.dp), contentPadding = TightPad) { BtnLabel(null, stringResource(R.string.pc_r_not)) }
                }
            }
            if (!danger && r.details.link.isNotBlank()) TextButton(onClick = onLink) { BtnLabel(Icons.Outlined.Link, stringResource(R.string.pc_link)) }
        }
    }
}

/** What was understood from a message — so it is clear what will be added before tapping "Add". */
@Composable
private fun FoundDetails(d: ParcelDetails) {
    val rows = listOfNotNull(
        (d.store.takeIf { it.isNotBlank() })?.let { "🛍️" to it },
        d.carrier.takeIf { it.isNotBlank() }?.let { "🚚" to carrierName(it) },
        (listOf(d.place, d.address).filter { it.isNotBlank() }.joinToString(", ").takeIf { it.isNotBlank() })?.let { "📍" to it },
        d.tracking.takeIf { it.isNotBlank() }?.let { "#" to it },
        d.code.takeIf { it.isNotBlank() }?.let { "🔑" to stringResource(R.string.pc_code_short, it) },
        d.recipient.takeIf { it.isNotBlank() }?.let { "👤" to it },
        d.deadline.takeIf { it.isNotBlank() }?.let { "⏳" to stringResource(R.string.pc_until, it) },
    )
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), RoundedCornerShape(12.dp)).padding(12.dp).testTag("pc_found"),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.pc_found), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        if (rows.isEmpty()) Text(stringResource(R.string.pc_found_none), style = MaterialTheme.typography.bodySmall)
        rows.forEach { (icon, v) ->
            Row(verticalAlignment = Alignment.Top) {
                Text(icon, modifier = Modifier.width(26.dp), style = MaterialTheme.typography.bodyMedium)
                Text(v, style = MaterialTheme.typography.bodyMedium, fontFamily = if (icon == "#") FontFamily.Monospace else null)
            }
        }
    }
}

@Composable
private fun sourceName(s: String) = when (s) {
    "SMS" -> "SMS"; "WHATSAPP" -> "WhatsApp"; "EMAIL" -> stringResource(R.string.pc_src_email); "SHARE" -> stringResource(R.string.pc_src_share); else -> stringResource(R.string.pc_src_manual)
}

@Composable
private fun reasonLines(reasons: List<String>, bySb: Boolean): List<String> = reasons.mapNotNull { r ->
    when (r) {
        "safe_browsing" -> stringResource(R.string.pc_why_sb)
        "lookalike" -> stringResource(R.string.pc_why_lookalike)
        "asks_payment" -> stringResource(R.string.pc_why_payment)
        "punycode" -> stringResource(R.string.pc_why_punycode)
        "ip" -> stringResource(R.string.pc_why_ip)
        "risky_ending" -> stringResource(R.string.pc_why_tld)
        "not_secure" -> stringResource(R.string.pc_why_http)
        "unknown_site" -> stringResource(R.string.pc_why_unknown)
        "short_link" -> stringResource(R.string.pc_why_short)
        "sb_clean" -> stringResource(R.string.pc_why_sb_clean)
        else -> null
    }
} + if (reasons.isEmpty()) listOf(stringResource(R.string.pc_why_unsure)) else emptyList()

/**
 * The safety screen before any link opens: the real address in big letters, what the check found, and the safe
 * alternative (the carrier's official site). Unknown → opening needs an extra confirmation; dangerous → no button at all.
 */
@Composable
private fun LinkGateDialog(url: String, res: LinkGuard.Result?, onTrust: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    var sure by remember { mutableStateOf(false) }
    fun open(u: String) { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }; onClose() }
    AlertDialog(
        onDismissRequest = onClose,
        icon = { Icon(when (res?.verdict) { LinkGuard.Verdict.SAFE -> Icons.Outlined.VerifiedUser; LinkGuard.Verdict.DANGER -> Icons.Outlined.GppBad; else -> Icons.Outlined.GppMaybe }, null) },
        title = { Text(stringResource(when (res?.verdict) { null -> R.string.pc_g_checking; LinkGuard.Verdict.SAFE -> R.string.pc_g_safe; LinkGuard.Verdict.DANGER -> R.string.pc_g_danger; else -> R.string.pc_g_unknown })) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (res == null) { CircularProgressIndicator(); return@Column }
                Text(stringResource(R.string.pc_g_leads_to), style = MaterialTheme.typography.labelMedium)
                Text(res.host, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("pc_gate_host"))
                Text(res.finalUrl.take(140), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                reasonLines(res.reasons, res.bySafeBrowsing).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                if (res.bySafeBrowsing) Text(stringResource(R.string.pc_sb_attribution), style = MaterialTheme.typography.labelSmall)
                if (res.verdict == LinkGuard.Verdict.DANGER) Text(stringResource(R.string.pc_r_danger_tip), fontWeight = FontWeight.SemiBold)
                LinkGuard.homePages[res.officialCarrier.ifBlank { carrierGuess(res.host) }]?.let { home ->
                    HorizontalDivider()
                    Text(stringResource(R.string.pc_g_safer), style = MaterialTheme.typography.bodySmall)
                    FilledTonalButton(onClick = { open(home) }) { Text(stringResource(R.string.pc_g_official)) }
                }
                if (res.verdict == LinkGuard.Verdict.UNKNOWN) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(sure, { sure = it }); Text(stringResource(R.string.pc_g_i_understand), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            when (res?.verdict) {
                LinkGuard.Verdict.SAFE -> Button(onClick = { open(res.finalUrl) }) { Text(stringResource(R.string.pc_g_open)) }
                LinkGuard.Verdict.UNKNOWN -> Column(horizontalAlignment = Alignment.End) {
                    TextButton(enabled = sure, onClick = { open(res.finalUrl) }) { Text(stringResource(R.string.pc_g_open_anyway)) }
                    if (sure) TextButton(onClick = { onTrust(res.host); open(res.finalUrl) }) { Text(stringResource(R.string.pc_g_trust, res.host)) }
                }
                else -> {}
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.close)) } },
    )
}

/** For a look-alike site, offer the real carrier it pretends to be. */
private fun carrierGuess(host: String): String = when {
    host.contains("post") || host.contains("doar") -> "israel_post"
    host.contains("dhl") -> "dhl"; host.contains("ups") -> "ups"; host.contains("fedex") -> "fedex"
    host.contains("amazon") -> "amazon"; host.contains("aliexpress") || host.contains("cainiao") -> "aliexpress"
    host.contains("cheetah") || host.contains("chita") -> "cheetah"; host.contains("hfd") -> "hfd"
    else -> ""
}

@Composable
private fun ParcelEditDialog(p: ShownParcel?, onDismiss: () -> Unit, onSave: (ParcelDetails) -> Unit) {
    val d0 = p?.d ?: ParcelDetails()
    var d by remember { mutableStateOf(d0) }
    EditDialog(stringResource(if (p == null) R.string.pc_add else R.string.chat_edit), d.store.isNotBlank() || d.place.isNotBlank() || d.code.isNotBlank() || d.tracking.isNotBlank(),
        onDismiss, { onSave(d) }) {
        ChoiceIn(stringResource(R.string.pc_f_carrier), carrierChoices(), d.carrier) { d = d.copy(carrier = it) }
        TextIn(stringResource(R.string.pc_f_store), d.store) { d = d.copy(store = it) }
        TextIn(stringResource(R.string.pc_f_place), d.place) { d = d.copy(place = it) }
        TextIn(stringResource(R.string.pc_f_address), d.address) { d = d.copy(address = it, lat = null, lng = null) }
        TextIn(stringResource(R.string.pc_code), d.code) { d = d.copy(code = it.trim()) }
        TextIn(stringResource(R.string.pc_f_recipient), d.recipient) { d = d.copy(recipient = it) }
        TextIn(stringResource(R.string.pc_f_tracking), d.tracking) { d = d.copy(tracking = it.trim().uppercase()) }
        TextIn(stringResource(R.string.pc_f_deadline), d.deadline) { d = d.copy(deadline = it, deadlineAt = ParcelParser.deadlineAtOf(it)) }
        TextIn(stringResource(R.string.pc_f_link), d.link) { d = d.copy(link = it.trim()) }
        Text(stringResource(R.string.pc_f_link_note), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun PasteDialog(vm: ParcelsViewModel, familyId: String, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val res by vm.pasteResult.collectAsState()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pc_paste)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.pc_paste_body), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(text, { text = it; vm.clearPaste() }, minLines = 4, modifier = Modifier.fillMaxWidth().testTag("pc_paste_text"))
                res?.let { r ->
                    when (r.kind) {
                        "ignored" -> Text(stringResource(R.string.pc_share_not_parcel), color = MaterialTheme.colorScheme.error)
                        else -> {
                            FoundDetails(r.parsed.details)
                            r.link?.let { l -> Text(stringResource(when (l.verdict) { LinkGuard.Verdict.SAFE -> R.string.pc_g_safe; LinkGuard.Verdict.DANGER -> R.string.pc_g_danger; else -> R.string.pc_g_unknown }) + " · " + l.host,
                                color = if (l.verdict == LinkGuard.Verdict.DANGER) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val r = res
            if (r == null || r.kind == "ignored") TextButton(enabled = text.isNotBlank(), onClick = { vm.evaluate(text) }) { Text(stringResource(R.string.pc_check)) }
            else TextButton(onClick = {
                val fam = familyId
                val safe = r.link?.verdict == LinkGuard.Verdict.SAFE
                vm.saveManual(fam, null, r.parsed.details.copy(link = if (safe) r.link?.finalUrl.orEmpty() else ""))
                onDismiss()
            }) { Text(stringResource(R.string.pc_r_add)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Today: "2 parcels waiting" with the first place and code — only shown when something waits or needs checking. */
@Composable
fun ParcelsTodayCard(vm: ParcelsViewModel, familyId: String, onOpen: () -> Unit) {
    val list by remember(familyId) { vm.parcels(familyId) }.collectAsState(initial = emptyList())
    val review by vm.review.collectAsState()
    val waiting = list.filter { it.e.status != "COLLECTED" }
    val toCheck = review.count { it.familyId.isBlank() || it.familyId == familyId }
    if (waiting.isEmpty() && toCheck == 0) return
    Card(Modifier.fillMaxWidth().clickable(onClick = onOpen).testTag("today_parcels"), shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("📦", fontSize = 28.sp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(if (waiting.isNotEmpty()) stringResource(R.string.pc_today_title, waiting.size) else stringResource(R.string.pc_today_check, toCheck),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                val first = waiting.firstOrNull()?.d
                if (first != null) Text(listOf(first.place.ifBlank { first.store }, first.code.takeIf { it.isNotBlank() }?.let { stringResource(R.string.pc_code_short, it) })
                    .filter { !it.isNullOrBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (waiting.isNotEmpty() && toCheck > 0) Text(stringResource(R.string.pc_today_check, toCheck), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
