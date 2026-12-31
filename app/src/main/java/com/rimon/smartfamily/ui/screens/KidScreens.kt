package com.rimon.smartfamily.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.repeatOnLifecycle
import com.rimon.smartfamily.R
import com.rimon.smartfamily.smart.Cities
import com.rimon.smartfamily.smart.JewishDays
import com.rimon.smartfamily.ui.ChatViewModel
import com.rimon.smartfamily.ui.HomeLifeViewModel
import com.rimon.smartfamily.ui.RecordsViewModel
import com.rimon.smartfamily.ui.ShoppingViewModel
import com.rimon.smartfamily.ui.components.Celebration
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date

private val STICKERS = listOf("👍", "❤️", "😂", "🎉", "😘", "🙏", "😮", "😢", "🤗", "👋")

// ---------------- chat ----------------

@Composable
fun KidChatListScreen(vm: ChatViewModel, viewer: Viewer, onLook: () -> Unit, onOpen: (String) -> Unit) {
    val members by remember(viewer.familyId) { vm.members(viewer.familyId) }.collectAsState(initial = emptyList())
    val people by vm.people.collectAsState(initial = emptyList())
    val chats by remember(viewer.userId) { vm.chats(viewer.userId) }.collectAsState(initial = emptyList())
    val reads by remember(viewer.familyId, viewer.userId) { vm.myReads(viewer.familyId, viewer.userId) }.collectAsState(initial = emptyList())
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val active = members.filter { it.status == "ACTIVE" }
    LaunchedEffect(Unit) { if (vm.signedIn) life.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) { vm.liveList() } }
    LaunchedEffect(viewer.familyId, active.size) { if (vm.signedIn && active.any { it.userId == viewer.userId }) vm.prepare(viewer.familyId, active.map { it.userId }) }
    val mine = chats.filter { it.kind != "ALBUM" && it.familyId == viewer.familyId }
    // someone I have not talked with yet: one tap starts a chat of the two of us
    val direct = mine.filter { it.kind == "DIRECT" }.flatMap { it.members.split(',') }.toSet()
    val others = active.filter { it.userId != viewer.userId && !it.userId.startsWith("child-") && it.userId !in direct }
    Column(Modifier.fillMaxSize()) {
        KidHeader(stringResource(R.string.kd_hello, active.firstOrNull { it.userId == viewer.userId }?.displayName.orEmpty()), onLook = onLook)
        LazyVerticalGrid(GridCells.Adaptive(320.dp), contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (mine.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { KidEmpty("💬", stringResource(R.string.kd_chat_soon)) }
            items(mine, key = { it.id }) { chat ->
                val preview by remember(chat.id) { vm.lastPreview(chat.id) }.collectAsState(initial = "")
                val unread = chat.lastMessageAt > (reads.firstOrNull { it.chatId == chat.id }?.lastReadAt ?: 0L) && preview.isNotEmpty()
                val title = chatTitle(chat, people, viewer.userId)
                KidCard(onClick = { onOpen(chat.id) }, strong = unread, modifier = Modifier.testTag("kid_chat")) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        if (chat.kind == "DIRECT") KidLetter(title, 60) else KidPicture(if (chat.kind == "FAMILY") "👨‍👩‍👧" else "💬", 60)
                        Column(Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.titleLarge)
                            Text(preview.ifBlank { stringResource(R.string.kd_chat_first) }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (unread) Badge(containerColor = MaterialTheme.colorScheme.primary) { Text(stringResource(R.string.kd_new), Modifier.padding(4.dp)) }
                    }
                }
            }
            if (others.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Text(stringResource(R.string.kd_write_to), style = MaterialTheme.typography.titleLarge) }
            items(others, key = { "p" + it.id }) { p ->
                KidCard(onClick = { vm.createChat(viewer.familyId, p.displayName, listOf(p.userId), true) }) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) { KidLetter(p.displayName); Text(p.displayName, style = MaterialTheme.typography.titleLarge) }
                }
            }
        }
    }
}

private fun onlyEmoji(t: String) = t.isNotBlank() && t.length <= 12 && t.none { it.isLetterOrDigit() } && t.codePoints().anyMatch { it > 0x2190 }

@Composable
fun KidChatScreen(vm: ChatViewModel, viewer: Viewer, chatId: String, onBack: () -> Unit) {
    val chat by remember(chatId) { vm.chat(chatId) }.collectAsState(initial = null)
    val c = chat ?: return
    val ctx = LocalContext.current
    val people by vm.people.collectAsState(initial = emptyList())
    val messages by remember(chatId) { vm.shown(chatId) }.collectAsState(initial = emptyList())
    val polls by remember(viewer.familyId) { vm.polls(viewer.familyId) }.collectAsState(initial = emptyList())
    val votes by remember(viewer.familyId) { vm.votes(viewer.familyId) }.collectAsState(initial = emptyList())
    val recording by vm.recording.collectAsState()
    val busy by vm.busy.collectAsState()
    val names = people.associate { it.userId to it.displayName }
    val speaker = rememberSpeaker()
    var text by rememberSaveable { mutableStateOf("") }
    val list = rememberLazyListState()
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(c.id) { life.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) { vm.live(c) } }
    val hasBefore = messages.any { it.before }
    val visible = messages.filter { !it.before }.filter { c.disappearDays <= 0 || it.entity.sentAt >= System.currentTimeMillis() - c.disappearDays * 86_400_000L }
    LaunchedEffect(visible.size) { if (visible.isNotEmpty()) list.animateScrollToItem(visible.size - (if (hasBefore) 0 else 1)) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) vm.sendMedia(c, it, "image") }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) vm.startRecording() }
    // leaving while recording never sends by accident
    androidx.compose.runtime.DisposableEffect(c.id) { onDispose { if (vm.recording.value) vm.stopRecording(c, send = false) } }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.size(56.dp)) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back), Modifier.size(32.dp)) }
            Text(chatTitle(c, people, viewer.userId), style = MaterialTheme.typography.headlineSmall)
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (hasBefore) item(key = "before") { BeforeRow() }
            items(visible, key = { it.entity.id }) { m ->
                val me = m.entity.senderId == viewer.userId
                val p = m.payload
                Column(Modifier.fillMaxWidth(), horizontalAlignment = if (me) Alignment.End else Alignment.Start) {
                    if (!me) Text(names[m.entity.senderId].orEmpty(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    val body = when { p == null -> stringResource(R.string.chat_encrypted); p.deleted -> stringResource(R.string.chat_deleted); else -> p.text }
                    if (p != null && !p.deleted && m.entity.kind == "text" && onlyEmoji(body)) Text(body, fontSize = 60.sp)
                    else Surface(shape = RoundedCornerShape(22.dp), color = if (me) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.widthIn(max = 440.dp)) {
                        Box(Modifier.padding(12.dp)) {
                            when {
                                p == null || p.deleted -> Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                m.entity.kind == "image" -> ImageContent(vm, m)
                                m.entity.kind == "voice" -> VoiceContent(vm, m, p.transcript)
                                m.entity.kind == "file" || m.entity.kind == "video" -> FileContent(vm, m)
                                p.cardType == "poll" -> PollContent(vm, viewer, polls.firstOrNull { it.id == p.cardId }, votes, names, p.cardTitle) { }
                                else -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { speaker.say(body) }) {
                                    Text(body, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleLarge); SayButton(speaker, body)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (recording) Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("🔴 " + stringResource(R.string.kd_recording), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                OutlinedButton(onClick = { vm.stopRecording(c, send = false) }) { Text(stringResource(R.string.cancel)) }
                Button(onClick = { vm.stopRecording(c, send = true) }, modifier = Modifier.heightIn(min = 56.dp)) { Text(stringResource(R.string.chat_send)) }
            }
        } else {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
                STICKERS.forEach { e -> Text(e, fontSize = 34.sp, modifier = Modifier.clip(CircleShape).clickable { vm.sendText(c, e, "") }.padding(8.dp)) }
            }
            Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, modifier = Modifier.size(52.dp)) { Icon(Icons.Outlined.Image, stringResource(R.string.chat_attach_photo), Modifier.size(30.dp)) }
                OutlinedTextField(text, { text = it }, placeholder = { Text(stringResource(R.string.chat_type)) }, shape = RoundedCornerShape(24.dp), textStyle = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).heightIn(max = 140.dp).testTag("kid_chat_input"))
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(64.dp).testTag("kid_chat_go"), onClick = {
                    if (text.isNotBlank()) { vm.sendText(c, text, ""); text = "" }
                    else if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.startRecording() else mic.launch(Manifest.permission.RECORD_AUDIO)
                }) {
                    Box(contentAlignment = Alignment.Center) {
                        if (text.isNotBlank()) Icon(Icons.AutoMirrored.Outlined.Send, stringResource(R.string.chat_send), Modifier.size(32.dp)) else Icon(Icons.Outlined.Mic, stringResource(R.string.kd_record), Modifier.size(34.dp))
                    }
                }
            }
        }
    }
}

// ---------------- chores and points ----------------

@Composable
fun KidTasksScreen(vm: HomeLifeViewModel, viewer: Viewer, onLook: () -> Unit) {
    val chores by remember(viewer.familyId) { vm.chores(viewer.familyId) }.collectAsState(initial = emptyList())
    val today = LocalDate.now(JewishDays.ZONE)
    val start = JewishDays.startMs(today)
    val end = JewishDays.startMs(today.plusDays(1))
    val done by remember(viewer.familyId, start) { vm.completionsSince(viewer.familyId, start) }.collectAsState(initial = emptyList())
    val balances by remember(viewer.familyId) { vm.balances(viewer.familyId) }.collectAsState(initial = emptyList())
    val rewards by remember(viewer.familyId) { vm.rewards(viewer.familyId) }.collectAsState(initial = emptyList())
    val speaker = rememberSpeaker()
    val points = balances.firstOrNull { it.userId == viewer.userId }?.total ?: 0
    val mineDone = done.filter { it.doneBy == viewer.userId && it.deletedAt == null }
    val mine = chores.filter { it.assignee == viewer.userId }
    val now = mine.filter { it.nextDue in 1 until end }.sortedBy { it.nextDue }
    val help = chores.filter { it.assignee.isEmpty() && it.nextDue in 1 until end }
    val later = mine.filter { it.nextDue >= end }.sortedBy { it.nextDue }.take(6)
    val goal = rewards.filter { it.deletedAt == null }.sortedBy { it.cost }.let { l -> l.firstOrNull { it.cost > points } ?: l.lastOrNull() }
    var party by remember { mutableIntStateOf(0) }
    val whole: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }

    @Composable fun row(ch: com.rimon.smartfamily.data.db.ChoreEntity) = KidCard(modifier = Modifier.testTag("kid_chore")) {
        // on a phone the button gets its own line, so the words are not cut
        val side = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600
        val button: @Composable (Modifier) -> Unit = { m ->
            Button(onClick = { vm.complete(ch, viewer.userId, needsApproval = true); party++ }, modifier = m.heightIn(min = 56.dp).testTag("kid_done")) { Text(stringResource(R.string.kd_did_it), style = MaterialTheme.typography.titleMedium) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            KidPicture(KidLook.chorePicture(ch.title))
            Column(Modifier.weight(1f)) {
                Text(ch.title, style = MaterialTheme.typography.titleLarge)
                if (ch.points > 0) Text("⭐ " + stringResource(R.string.kd_points, ch.points), style = MaterialTheme.typography.bodyLarge)
            }
            SayButton(speaker, ch.title)
            if (side) button(Modifier)
        }
        if (!side) button(Modifier.fillMaxWidth())
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column {
            KidHeader(stringResource(R.string.kd_tasks_title), stringResource(R.string.kd_tasks_count, now.size), onLook)
            LazyVerticalGrid(GridCells.Adaptive(340.dp), contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item(span = whole) {
                    KidCard(strong = true) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("⭐ " + stringResource(R.string.kd_my_points, points), style = MaterialTheme.typography.headlineSmall)
                            goal?.let { g ->
                                LinearProgressIndicator(progress = { (points / g.cost.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(16.dp).clip(RoundedCornerShape(8.dp)))
                                Text(if (points >= g.cost) stringResource(R.string.kd_reward_ready, g.title) else stringResource(R.string.kd_reward_left, g.cost - points, g.title), style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
                if (now.isEmpty() && help.isEmpty()) item(span = whole) { KidEmpty("🎉", stringResource(R.string.kd_tasks_free)) }
                items(now, key = { it.id }) { row(it) }
                if (mineDone.isNotEmpty()) item(span = whole) { Text(stringResource(R.string.kd_done_today), style = MaterialTheme.typography.titleLarge) }
                items(mineDone, key = { "d" + it.id }) { d ->
                    KidCard {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            KidPicture("✅")
                            Column { Text(d.title, style = MaterialTheme.typography.titleMedium); Text(stringResource(if (d.approved) R.string.kd_approved else R.string.kd_wait_approval), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
                if (help.isNotEmpty()) item(span = whole) { Text(stringResource(R.string.kd_can_help), style = MaterialTheme.typography.titleLarge) }
                items(help, key = { it.id }) { row(it) }
                if (later.isNotEmpty()) item(span = whole) { Text(stringResource(R.string.kd_later), style = MaterialTheme.typography.titleLarge) }
                items(later, key = { "l" + it.id }) { ch ->
                    KidCard { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        KidPicture(KidLook.chorePicture(ch.title), 44); Column { Text(ch.title, style = MaterialTheme.typography.titleMedium); Text(dateText(JewishDays.toLocal(ch.nextDue).toString()), style = MaterialTheme.typography.bodyMedium) } } }
                }
            }
        }
        if (party > 0) Celebration(party)
    }
}

// ---------------- morning and evening ----------------

@Composable
fun KidRoutineScreen(vm: RecordsViewModel, viewer: Viewer, onLook: () -> Unit) {
    val steps by remember(viewer.familyId) { vm.routine(viewer.familyId) }.collectAsState(initial = emptyList())
    val checks by remember(viewer.familyId) { vm.checks(viewer.familyId) }.collectAsState(initial = emptyList())
    var part by rememberSaveable { mutableStateOf(if (java.time.LocalTime.now().hour in 4..13) "MORNING" else "EVENING") }
    var chosen by rememberSaveable(part) { mutableStateOf("") }
    val today = LocalDate.now()
    val dow = today.dayOfWeek.value % 7
    val mine = steps.filter { it.userId == viewer.userId && it.part == part && (it.days shr dow) and 1 == 1 && it.deletedAt == null }.sortedBy { it.sort }
    fun check(id: String) = checks.firstOrNull { it.stepId == id && it.date == today.toString() && it.deletedAt == null }
    val left = mine.filter { check(it.id)?.done != true }
    val cur = mine.firstOrNull { it.id == chosen } ?: left.firstOrNull()
    val speaker = rememberSpeaker()
    val allDone = mine.isNotEmpty() && left.isEmpty()
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            KidHeader(stringResource(if (part == "MORNING") R.string.kd_morning else R.string.kd_evening), if (mine.isEmpty()) null else stringResource(R.string.kids_progress, mine.size - left.size, mine.size), onLook)
            Box(Modifier.padding(horizontal = 16.dp)) { ChoiceIn(null, listOf("MORNING" to "☀️ " + stringResource(R.string.kids_morning), "EVENING" to "🌙 " + stringResource(R.string.kids_evening)), part) { part = it } }
            if (mine.isEmpty()) KidEmpty("🧩", stringResource(R.string.kd_routine_none))
            else {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    mine.forEach { s -> Box(Modifier.clip(CircleShape).clickable { chosen = s.id }) { KidPicture(if (check(s.id)?.done == true) "✅" else s.emoji, if (s.id == cur?.id) 64 else 48, done = s.id == cur?.id) } }
                }
                if (allDone && (chosen.isEmpty() || cur == null)) KidEmpty("🏆", stringResource(R.string.kids_all_done))
                else cur?.let { s ->
                    val isDone = check(s.id)?.done == true
                    Text(s.emoji, fontSize = 140.sp, modifier = Modifier.padding(top = 12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) { Text(s.title, style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center); SayButton(speaker, s.title) }
                    Button(onClick = { vm.toggleCheck(s, today.toString(), check(s.id)); chosen = "" }, modifier = Modifier.padding(24.dp).fillMaxWidth().widthIn(max = 480.dp).heightIn(min = 84.dp).testTag("kid_step_done")) {
                        Text(stringResource(if (isDone) R.string.kd_not_yet else R.string.kd_finished), style = MaterialTheme.typography.headlineSmall)
                    }
                }
            }
        }
        Celebration(if (allDone) "$part|$today" else null)
    }
}

// ---------------- today, tomorrow and what we wait for ----------------

@Composable
fun KidCalendarScreen(vm: HomeLifeViewModel, viewer: Viewer, city: String, onLook: () -> Unit) {
    val events by remember(viewer.familyId) { vm.events(viewer.familyId) }.collectAsState(initial = emptyList())
    val dates by remember(viewer.familyId) { vm.dates(viewer.familyId) }.collectAsState(initial = emptyList())
    val today = LocalDate.now(JewishDays.ZONE)
    val time = DateFormat.getTimeInstance(DateFormat.SHORT)
    val z = remember(city) { Cities.byKey(city) }
    val speaker = rememberSpeaker()
    val allDay = stringResource(R.string.kd_all_day)
    data class Line(val emoji: String, val text: String, val sub: String)
    fun picture(t: String) = when { listOf("רופא", "שיניים", "doctor").any { it in t } -> "🩺"; listOf("חוג", "אימון", "כדור").any { it in t } -> "⚽"; listOf("בית ספר", "כיתה", "school").any { it in t } -> "🏫"; listOf("מסיב", "יום הולדת", "party").any { it in t } -> "🎂"; listOf("טיול", "נסיעה", "trip").any { it in t } -> "🚌"; else -> "📌" }
    fun dayLines(d: LocalDate): List<Line> {
        val a = JewishDays.startMs(d); val b = JewishDays.startMs(d.plusDays(1))
        val h = JewishDays.info(d, z).holidays.map { Line("✨", it, "") }
        val p = dates.filter { it.deletedAt == null }.filter { vm.dateOccurrences(it, d, d).isNotEmpty() }.map { Line(if (it.type == "BIRTHDAY") "🎂" else "💛", it.title, "") }
        val e = vm.expand(events, a, b).filter { it.start.time < b && it.end.time >= a }.sortedBy { it.start }.map { Line(picture(it.event.title), it.event.title, if (it.event.allDay) allDay else time.format(it.start)) }
        return h + p + e
    }
    val ahead = remember(dates, today, city) {
        val b = dates.filter { it.deletedAt == null && it.type != "YAHRZEIT" }.flatMap { d -> vm.dateOccurrences(d, today.plusDays(2), today.plusDays(90)).take(1).map { Triple(it.first, if (d.type == "BIRTHDAY") "🎂" else "💛", d.title) } }
        val seen = HashSet<String>()
        val skip = listOf("ראש חודש", "שקלים", "זכור", "פרה", "החודש", "Rosh Chodesh")   // a child waits for the holidays themselves
        val h = (2L..90L).flatMap { n -> val d = today.plusDays(n); JewishDays.info(d, z).let { i -> if (i.fast) emptyList() else i.holidays.filter { t -> skip.none { it in t } && seen.add(t) }.take(1).map { Triple(d, "✨", it) } } }
        (b + h).sortedBy { it.first }.take(8)
    }
    Column(Modifier.fillMaxSize()) {
        KidHeader(stringResource(R.string.kd_calendar_title), dateText(today.toString()), onLook)
        LazyVerticalGrid(GridCells.Adaptive(320.dp), contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(R.string.kd_today to today, R.string.kd_tomorrow to today.plusDays(1)).forEach { (label, d) ->
                item(key = d.toString()) {
                    val lines = dayLines(d)
                    KidCard(strong = d == today) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text((if (d == today) "☀️ " else "🌙 ") + stringResource(label), style = MaterialTheme.typography.headlineSmall)
                            if (lines.isEmpty()) Text(stringResource(R.string.kd_day_free), style = MaterialTheme.typography.titleMedium)
                            lines.forEach { l -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(l.emoji, fontSize = 32.sp); Column(Modifier.weight(1f)) { Text(l.text, style = MaterialTheme.typography.titleLarge); if (l.sub.isNotEmpty()) Text(l.sub, style = MaterialTheme.typography.bodyLarge) }; SayButton(speaker, l.text + " " + l.sub) } }
                        }
                    }
                }
            }
            if (ahead.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Text(stringResource(R.string.kd_ahead), style = MaterialTheme.typography.titleLarge) }
            items(ahead, key = { it.first.toString() + it.third }) { (d, e, t) ->
                KidCard { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    KidPicture(e); Column { Text(t, style = MaterialTheme.typography.titleLarge); Text(stringResource(R.string.kd_in_days, java.time.temporal.ChronoUnit.DAYS.between(today, d).toInt()), style = MaterialTheme.typography.bodyLarge) } } }
            }
        }
    }
}

// ---------------- asking for something from the shop ----------------

@Composable
fun KidShoppingScreen(vm: ShoppingViewModel, viewer: Viewer, hebrew: Boolean, onLook: () -> Unit) {
    val ctx = LocalContext.current
    val lists by remember(viewer.familyId) { vm.lists(viewer.familyId) }.collectAsState(initial = emptyList())
    val list = lists.filter { it.deletedAt == null }.maxByOrNull { it.updatedAt }
    var text by rememberSaveable { mutableStateOf("") }
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { t -> list?.let { vm.addText(it.id, t, true) } }
    }
    Column(Modifier.fillMaxSize()) {
        KidHeader(stringResource(R.string.kd_shop_title), stringResource(R.string.kd_shop_sub), onLook)
        if (list == null) { KidEmpty("🛒", stringResource(R.string.kd_shop_none)); return@Column }
        val items by remember(list.id) { vm.items(list.id) }.collectAsState(initial = emptyList())
        val mine = items.filter { it.addedBy == viewer.userId && it.deletedAt == null }.sortedByDescending { it.createdAt }.take(12)
        LazyVerticalGrid(GridCells.Adaptive(90.dp), contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val whole: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
            item(span = whole) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(text, { text = it }, placeholder = { Text(stringResource(R.string.kd_shop_what)) }, singleLine = true, shape = RoundedCornerShape(24.dp), modifier = Modifier.weight(1f).testTag("kid_shop_input"))
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(60.dp).testTag("kid_shop_go"), onClick = {
                        if (text.isNotBlank()) { vm.addText(list.id, text, true); text = "" }
                        else runCatching { speech.launch(android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, if (hebrew) "he-IL" else "en-US").putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, ctx.getString(R.string.kd_shop_what))) }
                    }) { Box(contentAlignment = Alignment.Center) { if (text.isNotBlank()) Icon(Icons.AutoMirrored.Outlined.Send, stringResource(R.string.chat_send), Modifier.size(28.dp)) else Icon(Icons.Outlined.Mic, stringResource(R.string.kd_record), Modifier.size(30.dp)) } }
                }
            }
            if (mine.isNotEmpty()) item(span = whole) { Text(stringResource(R.string.kd_shop_mine), style = MaterialTheme.typography.titleLarge) }
            items(mine, key = { "m" + it.id }, span = { GridItemSpan(maxLineSpan) }) { i ->
                KidCard(modifier = Modifier.testTag("kid_request")) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    KidPicture(KidLook.productPicture(i.name), 44); Text(i.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    Text(if (i.checked) "🛍️ " + stringResource(R.string.kd_bought) else if (i.status == "REQUESTED") "⏳ " + stringResource(R.string.kd_waiting) else "👍 " + stringResource(R.string.kd_shop_ok), style = MaterialTheme.typography.titleMedium) } }
            }
            item(span = whole) { Text(stringResource(R.string.kd_shop_pick), style = MaterialTheme.typography.titleLarge) }
            items(KidLook.products, key = { it.first }) { (e, n) ->
                val name = if (hebrew) n.first else n.second
                val asked = items.any { it.name == name && !it.checked && it.deletedAt == null }
                Surface(onClick = { if (!asked) vm.addText(list.id, name, true) }, shape = RoundedCornerShape(22.dp), color = if (asked) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.padding(vertical = 12.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) { Text(if (asked) "✓" else e, fontSize = 40.sp); Text(name, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }
}
