package com.rimon.smartfamily.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.rimon.smartfamily.R
import com.rimon.smartfamily.data.db.ApplianceEntity
import com.rimon.smartfamily.data.db.ChatEntity
import com.rimon.smartfamily.data.db.HomeEntryEntity
import com.rimon.smartfamily.model.AppModule
import com.rimon.smartfamily.share.ShareInbox
import com.rimon.smartfamily.share.Shared
import com.rimon.smartfamily.share.SharedFile
import com.rimon.smartfamily.smart.Ics
import com.rimon.smartfamily.smart.SpeechParser
import com.rimon.smartfamily.ui.ApplianceViewModel
import com.rimon.smartfamily.ui.ChatViewModel
import com.rimon.smartfamily.ui.EntryFile
import com.rimon.smartfamily.ui.ExtrasViewModel
import com.rimon.smartfamily.ui.HomeLifeViewModel
import com.rimon.smartfamily.ui.InboxViewModel
import com.rimon.smartfamily.ui.ShoppingViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where something that was shared can go. */
enum class ShareTo { CHAT, DOCS, RECEIPT, APPLIANCE, CALENDAR, SHOPPING, PARCELS }

/** The places that fit what was shared, and that are open for this member. A child in the children's screens can send photos, as in the chat itself. */
fun shareTargets(s: Shared, on: Set<AppModule>, isChild: Boolean, kidView: Boolean): List<ShareTo> {
    val f = s.good
    if (f.isEmpty() && (s.files.isNotEmpty() || s.text.isBlank())) return emptyList()
    return buildList {
        if (AppModule.CHAT in on && (!kidView || f.all { it.isImage })) add(ShareTo.CHAT)
        if (f.isNotEmpty()) {
            if (isChild) return@buildList
            if (AppModule.HOME_BOOK in on && f.all { it.isImage || it.isPdf }) add(ShareTo.DOCS)
            if (AppModule.BUDGET in on && f.all { it.isImage }) add(ShareTo.RECEIPT)
            if (AppModule.APPLIANCES in on && f.size == 1 && f[0].isPdf) add(ShareTo.APPLIANCE)
            if (AppModule.CALENDAR in on && f.size == 1 && f[0].isIcs) add(ShareTo.CALENDAR)
        } else {
            if (AppModule.SHOPPING in on && !Regex("https?://\\S+").matches(s.text.trim())) add(ShareTo.SHOPPING)
            if (AppModule.PARCELS in on && !isChild) add(ShareTo.PARCELS)
        }
    }
}

private fun title(t: ShareTo) = when (t) { ShareTo.CHAT -> R.string.sh_chat; ShareTo.DOCS -> R.string.sec_documents; ShareTo.RECEIPT -> R.string.sh_receipt; ShareTo.APPLIANCE -> R.string.sh_appliance
    ShareTo.CALENDAR -> R.string.sh_calendar; ShareTo.SHOPPING -> R.string.sh_shopping; ShareTo.PARCELS -> R.string.mod_parcels }
private fun about(t: ShareTo) = when (t) { ShareTo.CHAT -> R.string.sh_chat_sub; ShareTo.DOCS -> R.string.sh_docs_sub; ShareTo.RECEIPT -> R.string.sh_receipt_sub; ShareTo.APPLIANCE -> R.string.sh_appliance_sub
    ShareTo.CALENDAR -> R.string.sh_calendar_sub; ShareTo.SHOPPING -> R.string.sh_shopping_sub; ShareTo.PARCELS -> R.string.sh_parcels_sub }
private fun emoji(t: ShareTo) = when (t) { ShareTo.CHAT -> "💬"; ShareTo.DOCS -> "📁"; ShareTo.RECEIPT -> "🧾"; ShareTo.APPLIANCE -> "🔌"; ShareTo.CALENDAR -> "📅"; ShareTo.SHOPPING -> "🛒"; ShareTo.PARCELS -> "📦" }

/** 3.2.2: "where should it go?" for what another app shared. [ready]: the family and what is open in it are known. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareInScreen(s: Shared, viewer: Viewer, on: Set<AppModule>, kidView: Boolean, ready: Boolean, inbox: InboxViewModel, chatVm: ChatViewModel, extras: ExtrasViewModel, appliances: ApplianceViewModel,
                  life: HomeLifeViewModel, shop: ShoppingViewModel, onGo: (String) -> Unit) {
    var step by rememberSaveable(s.id) { mutableStateOf<ShareTo?>(null) }
    val progress by inbox.progress.collectAsState()
    val error by inbox.error.collectAsState()
    var late by remember(s.id) { mutableStateOf(false) }
    LaunchedEffect(s.id) { inbox.clearError(); kotlinx.coroutines.delay(8_000); late = true }
    fun close() { if (progress == null) { inbox.clearError(); ShareInbox.close() } }
    fun done(route: String) { inbox.clearError(); ShareInbox.close(); onGo(route) }
    fun back() { if (progress == null) { inbox.clearError(); if (step != null) step = null else close() } }

    Dialog(onDismissRequest = { back() }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false)) {
        // the screen fills the phone: nothing behind it to darken, and the clock keeps its colour
        val window = (androidx.compose.ui.platform.LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
        val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
        SideEffect { window?.let { w -> w.setDimAmount(0f); w.setLayout(android.view.WindowManager.LayoutParams.MATCH_PARENT, android.view.WindowManager.LayoutParams.MATCH_PARENT)
            androidx.core.view.WindowCompat.getInsetsController(w, w.decorView).apply { isAppearanceLightStatusBars = light; isAppearanceLightNavigationBars = light } } }
        Surface(Modifier.fillMaxSize().testTag("share_in")) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (step != null) IconButton(onClick = { back() }, enabled = progress == null) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) } else Spacer(Modifier.width(12.dp))
                    Text(step?.let { stringResource(title(it)) } ?: stringResource(R.string.sh_where), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    IconButton(onClick = { close() }, enabled = progress == null, modifier = Modifier.testTag("share_close")) { Icon(Icons.Outlined.Close, stringResource(R.string.cancel)) }
                }
                progress?.let { p ->
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(if (p.total > 1) stringResource(R.string.sh_progress, p.done + 1, p.total) else stringResource(R.string.sh_working), Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium)
                }
                error?.let { e ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("share_error")) {
                        Text(stringResource(e), Modifier.padding(14.dp))
                    }
                }
                val target = step
                when {
                    s.loading || (!ready && !late) -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    !ready -> Text(stringResource(R.string.sh_no_family), Modifier.padding(20.dp))
                    target == null -> Pick(s, shareTargets(s, on, viewer.isChild, kidView), inbox) { inbox.clearError(); step = it }
                    target == ShareTo.CHAT -> ToChat(s, viewer, kidView, chatVm, inbox, progress != null) { done("chat/$it") }
                    target == ShareTo.DOCS -> ToDocs(s, viewer, extras, inbox, progress != null) { done("homebook/0") }
                    target == ShareTo.RECEIPT -> Simple(s, stringResource(R.string.sh_receipt_help), stringResource(R.string.sh_receipt_go)) {
                        s.good.forEach { extras.receipt(viewer.familyId, android.net.Uri.fromFile(it.file!!)) }; done("budget")
                    }
                    target == ShareTo.APPLIANCE -> ToAppliance(s.good.first(), viewer, appliances, inbox, progress != null) { done("appliance/$it") }
                    target == ShareTo.CALENDAR -> ToCalendar(s.good.first(), inbox) { life.importIcs(android.net.Uri.fromFile(s.good.first().file!!), viewer.familyId, viewer.userId); done("calendar") }
                    target == ShareTo.SHOPPING -> ToShopping(s.text, viewer) { shop.addSpoken(viewer.familyId, it, viewer.isChild); done("shopping") }
                    target == ShareTo.PARCELS -> Simple(s, stringResource(R.string.sh_parcels_help), stringResource(R.string.sh_check), progress == null) { inbox.toParcels(s.text) { done("parcels") } }
                }
            }
        }
    }
}

@Composable
private fun Body(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)

@Composable
private fun Pick(s: Shared, targets: List<ShareTo>, inbox: InboxViewModel, onPick: (ShareTo) -> Unit) = Body {
    Content(s)
    if (targets.isEmpty()) Text(stringResource(if (s.good.isEmpty() && s.files.isNotEmpty()) R.string.sh_nothing_good else R.string.sh_no_place), Modifier.testTag("share_none"), style = MaterialTheme.typography.bodyLarge)
    targets.forEach { t ->
        val ok = t != ShareTo.RECEIPT || inbox.aiReady
        Card(Modifier.fillMaxWidth().clip(CardDefaults.shape).clickable(enabled = ok) { onPick(t) }.testTag("share_to_${t.name.lowercase()}")) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(emoji(t), style = MaterialTheme.typography.headlineSmall)
                Column(Modifier.weight(1f)) {
                    Text(stringResource(title(t)), style = MaterialTheme.typography.titleMedium, color = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(if (ok) about(t) else R.string.sh_needs_ai), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** What was shared: small pictures, names, and next to a file that cannot be used — why. */
@Composable
private fun Content(s: Shared) {
    if (s.files.isEmpty()) {
        if (s.text.isNotBlank()) Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Text(s.text, Modifier.padding(14.dp), maxLines = 6, overflow = TextOverflow.Ellipsis)
        }
        return
    }
    val pics = s.good.filter { it.isImage }
    if (pics.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { pics.forEach { Thumb(it) } }
    s.files.filter { !it.isImage || it.problem != null || s.files.size == 1 }.forEach { f ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(if (f.isPdf) Icons.Outlined.PictureAsPdf else if (f.isVideo) Icons.Outlined.Videocam else Icons.AutoMirrored.Outlined.InsertDriveFile, null)
            Column(Modifier.weight(1f)) {
                Text(f.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (f.problem != null) Text(stringResource(f.problem), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                else Text(android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, f.size), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (s.left > 0) Text(stringResource(R.string.sh_too_many, ShareInbox.MAX_FILES, s.left), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Thumb(f: SharedFile) {
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, f.id) {
        value = withContext(Dispatchers.IO) { runCatching {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.file!!.path, o)
            var n = 1; while (minOf(o.outWidth, o.outHeight) / (n * 2) >= 240) n *= 2
            BitmapFactory.decodeFile(f.file.path, BitmapFactory.Options().apply { inSampleSize = n })?.asImageBitmap()
        }.getOrNull() }
    }
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.size(96.dp)) { bmp?.let { Image(it, f.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
}

@Composable
private fun Choice(selected: Boolean, text: String, sub: String?, tag: String, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).testTag(tag).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null, modifier = Modifier.padding(10.dp))
        Column(Modifier.weight(1f)) { Text(text, style = MaterialTheme.typography.bodyLarge); if (!sub.isNullOrBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }

@Composable
private fun Go(text: String, enabled: Boolean, onClick: () -> Unit) = Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("share_go")) { Text(text) }

@Composable
private fun Simple(s: Shared, help: String, go: String, enabled: Boolean = true, onGo: () -> Unit) = Body { Content(s); Text(help); Go(go, enabled, onGo) }

@Composable
private fun ToChat(s: Shared, viewer: Viewer, kidView: Boolean, vm: ChatViewModel, inbox: InboxViewModel, busy: Boolean, onDone: (String) -> Unit) {
    val all by remember(viewer.userId) { vm.chats(viewer.userId) }.collectAsState(initial = null)
    val people by remember(viewer.familyId) { vm.members(viewer.familyId) }.collectAsState(initial = emptyList())
    // an album takes pictures and videos only
    val chats = all?.filter { it.familyId == viewer.familyId && (it.kind != "ALBUM" || s.good.isNotEmpty() && s.good.all { f -> f.isImage || f.isVideo && !kidView }) }
    var picked by rememberSaveable(s.id) { mutableStateOf("") }
    var text by rememberSaveable(s.id) { mutableStateOf(s.text) }
    LaunchedEffect(chats?.size) { if (picked.isEmpty()) chats?.let { l -> picked = (l.singleOrNull() ?: l.firstOrNull { it.kind == "FAMILY" })?.id.orEmpty() } }
    Body {
        if (s.files.isNotEmpty()) Content(s)
        if (chats != null && chats.isEmpty()) { Text(stringResource(R.string.sh_no_chat)); return@Body }
        Text(stringResource(R.string.sh_which_chat), style = MaterialTheme.typography.titleSmall)
        Column { chats.orEmpty().forEach { c -> Choice(picked == c.id, (if (c.kind == "ALBUM") "🖼️ " else "") + chatTitle(c, people, viewer.userId), null, "share_chat_${c.id}") { picked = c.id } } }
        OutlinedTextField(text, { text = it }, label = { Text(stringResource(if (s.files.isEmpty()) R.string.sh_message else R.string.sh_message_opt)) }, maxLines = 6, modifier = Modifier.fillMaxWidth().testTag("share_text"))
        val chat = chats?.firstOrNull { it.id == picked }
        Go(stringResource(R.string.chat_send), !busy && chat != null && (s.good.isNotEmpty() || text.isNotBlank())) { chat?.let { c -> inbox.toChat(c, s, text) { onDone(c.id) } } }
    }
}

@Composable
private fun ToDocs(s: Shared, viewer: Viewer, vm: ExtrasViewModel, inbox: InboxViewModel, busy: Boolean, onDone: () -> Unit) {
    val entries by remember(viewer.familyId) { vm.section(viewer.familyId, "HOME") }.collectAsState(initial = emptyList())
    val fresh = remember(s.id) { vm.newHomeEntry(viewer.familyId, viewer.userId, "HOME") }
    var into by rememberSaveable(s.id) { mutableStateOf("") }        // "" = a new document
    var kind by rememberSaveable(s.id) { mutableStateOf("DOCUMENT") }
    var name by rememberSaveable(s.id) { mutableStateOf(s.good.firstOrNull()?.takeIf { !it.isImage }?.name?.substringBeforeLast('.').orEmpty()) }
    var expires by rememberSaveable(s.id) { mutableStateOf("") }
    Body {
        Content(s)
        Text(stringResource(R.string.sh_docs_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (into.isEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("DOCUMENT" to R.string.hk_document, "WARRANTY" to R.string.hk_warranty).forEach { (k, l) -> FilterChip(kind == k, { kind = k }, { Text(stringResource(l)) }) } }
            OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.hb_title)) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("share_doc_name"))
            DateField(stringResource(R.string.sh_until), expires, { expires = it }, Modifier.fillMaxWidth())
        }
        Go(stringResource(R.string.save), !busy && (into.isNotEmpty() || name.isNotBlank())) {
            val e = entries.firstOrNull { it.id == into } ?: fresh.copy(kind = kind, title = name.trim(), expiresAt = entryDate(expires))
            inbox.toDocument(e, s, onDone)
        }
        if (entries.isNotEmpty()) {
            Text(stringResource(R.string.sh_docs_existing), style = MaterialTheme.typography.titleSmall)
            Column {
                Choice(into.isEmpty(), stringResource(R.string.sh_docs_new), null, "share_doc_new") { into = "" }
                entries.forEach { e -> Choice(into == e.id, e.title, null, "share_doc_${e.id}") { into = e.id } }
            }
        }
    }
}

@Composable
private fun ToAppliance(f: SharedFile, viewer: Viewer, vm: ApplianceViewModel, inbox: InboxViewModel, busy: Boolean, onDone: (String) -> Unit) {
    val list by remember(viewer.familyId) { vm.appliances(viewer.familyId) }.collectAsState(initial = null)
    var picked by rememberSaveable(f.id) { mutableStateOf("") }
    var read by rememberSaveable(f.id) { mutableStateOf(true) }
    val a: ApplianceEntity? = list?.firstOrNull { it.id == picked }
    val canRead = inbox.aiReady && f.size < 19L * 1024 * 1024 && a != null && a.profile.isBlank()
    Body {
        Text(stringResource(R.string.sh_appliance_help), style = MaterialTheme.typography.bodyMedium)
        if (list?.isEmpty() == true) { Text(stringResource(R.string.sh_no_appliance)); return@Body }
        Column { list.orEmpty().forEach { x -> Choice(picked == x.id, x.name, if (vm.hasManual(x.id)) stringResource(R.string.sh_appliance_has) else listOf(x.brand, x.model).filter { it.isNotBlank() }.joinToString(" "), "share_apl_${x.id}") { picked = x.id } } }
        if (canRead) Row(Modifier.fillMaxWidth().clickable { read = !read }, verticalAlignment = Alignment.CenterVertically) { Checkbox(read, { read = it }); Text(stringResource(R.string.sh_appliance_read)) }
        Go(stringResource(R.string.save), !busy && a != null) { a?.let { inbox.toAppliance(vm, it, f, read && canRead) { onDone(it.id) } } }
    }
}

@Composable
private fun ToCalendar(f: SharedFile, inbox: InboxViewModel, onGo: () -> Unit) {
    val events by produceState<List<Ics.Parsed>?>(null, f.id) { value = inbox.events(f) }
    Body {
        val l = events ?: return@Body CircularProgressIndicator()
        if (l.isEmpty()) { Text(stringResource(R.string.sh_no_events), Modifier.testTag("share_none")); return@Body }
        Text(stringResource(R.string.sh_events, l.size), style = MaterialTheme.typography.titleSmall)
        l.take(8).forEach { e ->
            val fmt = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
            Text("• ${e.title} — " + fmt.format(java.util.Date(e.start)))
        }
        if (l.size > 8) Text("…")
        Go(stringResource(R.string.sh_calendar_go), true, onGo)
    }
}

@Composable
private fun ToShopping(shared: String, viewer: Viewer, onGo: (String) -> Unit) {
    var text by rememberSaveable(shared) { mutableStateOf(shared) }
    val items = remember(text) { SpeechParser.parse(text) }
    Body {
        OutlinedTextField(text, { text = it }, label = { Text(stringResource(R.string.sh_shopping_edit)) }, maxLines = 8, modifier = Modifier.fillMaxWidth().testTag("share_text"))
        Text(stringResource(R.string.sh_shopping_items, items.size), style = MaterialTheme.typography.titleSmall)
        items.take(30).forEach { Text("• ${it.name}") }
        if (viewer.isChild) Text(stringResource(R.string.sh_shopping_kid), style = MaterialTheme.typography.bodySmall)
        Go(stringResource(R.string.sh_shopping_go), items.isNotEmpty()) { onGo(text) }
    }
}

/** The files attached to a document: open, and (for adults) take off. */
@Composable
internal fun EntryFiles(e: HomeEntryEntity, canEdit: Boolean) {
    if (e.files.isBlank()) return
    val vm: InboxViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val loaded by produceState<Pair<Boolean, List<EntryFile>?>>(false to null, e.files) { value = true to vm.filesOf(e) }
    var busy by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<EntryFile?>(null) }
    if (!loaded.first) return
    val list = loaded.second ?: return Text("📎 " + stringResource(R.string.sh_files_locked), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.fillMaxWidth()) {
        list.forEach { f ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = busy.isEmpty(), modifier = Modifier.weight(1f).testTag("entry_file"), onClick = {
                    busy = f.path; failed = false
                    scope.launch { val x = vm.fetch(f); busy = ""; if (x == null) failed = true else openFile(ctx, x, f.mime) }
                }) { Text((if (f.mime.startsWith("image/")) "🖼️ " else "📎 ") + f.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (busy == f.path) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                if (canEdit) IconButton(onClick = { removing = f }) { Icon(Icons.Outlined.Close, stringResource(R.string.sh_file_remove)) }
            }
        }
        if (failed) Text(stringResource(R.string.sh_file_failed), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
    removing?.let { f -> AlertDialog(onDismissRequest = { removing = null }, title = { Text(stringResource(R.string.sh_file_remove)) }, text = { Text(stringResource(R.string.sh_file_remove_ask, f.name)) },
        confirmButton = { TextButton(onClick = { vm.removeFile(e, f); removing = null }) { Text(stringResource(R.string.delete)) } }, dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.cancel)) } }) }
}
