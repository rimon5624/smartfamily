package com.rimon.smartfamily.ui

import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rimon.smartfamily.R
import com.rimon.smartfamily.SmartFamilyApp
import com.rimon.smartfamily.data.db.ChoreEntity
import com.rimon.smartfamily.data.db.EventEntity
import com.rimon.smartfamily.data.db.FamilyDateEntity
import com.rimon.smartfamily.data.db.RewardEntity
import com.rimon.smartfamily.data.repo.ChoreTemplate
import com.rimon.smartfamily.data.repo.Schedule
import com.rimon.smartfamily.smart.Cities
import com.rimon.smartfamily.smart.ShabbatTimes
import com.rimon.smartfamily.smart.Zmanim
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

class HomeLifeViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as SmartFamilyApp).container
    private val repo = c.homeLife

    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 4)
    val messages = _messages.asSharedFlow()

    private fun launchSafe(block: suspend () -> Unit) = viewModelScope.launch {
        try { block() } catch (e: Exception) { _messages.tryEmit(UiMessage.Text(e.message ?: e.javaClass.simpleName)) }
    }

    private suspend fun uid() = c.settings.current().userId
    private suspend fun city() = Cities.byKey(c.settings.current().zmanimCity)

    fun chores(familyId: String) = repo.observeChores(familyId)
    fun completionsSince(familyId: String, since: Long) = repo.observeCompletionsSince(familyId, since)
    fun pending(familyId: String) = repo.observePendingApprovals(familyId)
    fun balances(familyId: String) = repo.observeBalances(familyId)
    fun rewards(familyId: String) = repo.observeRewards(familyId)
    fun dates(familyId: String) = repo.observeDates(familyId)
    fun events(familyId: String) = repo.observeEvents(familyId)
    fun members(familyId: String) = c.families.observeMembers(familyId)
    fun nextOccurrence(d: FamilyDateEntity) = repo.nextOccurrence(d)
    fun expand(events: List<EventEntity>, from: Long, to: Long) = repo.expand(events, from, to)
    fun dateOccurrences(d: FamilyDateEntity, from: java.time.LocalDate, to: java.time.LocalDate) = repo.occurrencesBetween(d, from, to)
    /** Writes an .ics with this family's events and dates (3 years of Hebrew dates) and returns a share intent. */
    suspend fun exportIcs(familyId: String, events: List<EventEntity>, dates: List<FamilyDateEntity>): android.content.Intent = withContext(Dispatchers.IO) {
        val ctx = getApplication<Application>()
        val today = java.time.LocalDate.now(); val until = today.plusYears(3)
        val from = System.currentTimeMillis() - 30 * 86_400_000L; val to = from + 3 * 366 * 86_400_000L
        val text = com.rimon.smartfamily.smart.Ics.export(
            events.filter { it.familyId == familyId },
            { e -> repo.expand(listOf(e), from, to).map { it.start.time to it.end.time } },
            dates.filter { it.deletedAt == null }.map { d -> d to repo.occurrencesBetween(d, today, until).map { it.first } },
        )
        val dir = java.io.File(ctx.cacheDir, "ics").apply { mkdirs() }
        val f = java.io.File(dir, "smartfamily.ics").apply { writeText(text) }
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        android.content.Intent.createChooser(
            android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/calendar").putExtra(android.content.Intent.EXTRA_STREAM, uri)
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION), null,
        )
    }

    /** Imports events from an .ics file (from Google Calendar, an invitation, a school calendar). */
    fun importIcs(uri: android.net.Uri, familyId: String, owner: String) = launchSafe {
        val ctx = getApplication<Application>()
        val text = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty() }
        val parsed = com.rimon.smartfamily.smart.Ics.parse(text)
        val existing = repo.allEventsForReminders().filter { it.familyId == familyId }.map { it.title to it.startAt }.toSet()
        var n = 0
        parsed.filter { (it.title to it.start) !in existing }.forEach { repo.saveEvent(com.rimon.smartfamily.smart.Ics.toEntity(it, familyId, owner)); n++ }
        _messages.tryEmit(UiMessage.Res(R.string.ics_imported, n.toString()))
    }

    // ---- 2.2 calendar import wizard: a secret iCal address from Google / Outlook, tested, then kept up to date ----
    private val _icsTest = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val icsTest = _icsTest.asStateFlow()
    fun testIcsUrl(url: String) = viewModelScope.launch {
        _icsTest.value = "…"
        _icsTest.value = runCatching { "ok:" + com.rimon.smartfamily.smart.IcsSubscriptions.fetch(url).size }
            .getOrElse { e -> "err:" + (if (e is java.net.UnknownHostException) "offline" else (e.message ?: "error")) }
    }
    fun subscribeIcs(url: String, familyId: String, owner: String, everyHours: Int) = launchSafe {
        val subs = com.rimon.smartfamily.smart.IcsSubscriptions
        subs.add(c.crypto, url, familyId, owner, everyHours)
        val n = subs.refreshOne(c, subs.list(c.crypto).last())
        _messages.tryEmit(UiMessage.Res(R.string.ics_imported, n.toString()))
    }
    fun icsSubscriptions() = com.rimon.smartfamily.smart.IcsSubscriptions.list(c.crypto)
    fun removeIcs(url: String) = com.rimon.smartfamily.smart.IcsSubscriptions.remove(c.crypto, url)

    fun setCalendar(hebFirst: Boolean? = null, basis: String? = null, view: String? = null, shabbatRow: Boolean? = null) =
        viewModelScope.launch { c.settings.setCalendar(hebFirst, basis, view, shabbatRow) }

    suspend fun shabbat(cityKey: String): ShabbatTimes = withContext(Dispatchers.Default) { Zmanim.nextShabbat(Cities.byKey(cityKey)) }

    fun newChoreDraft(familyId: String, userId: String) = ChoreEntity(id = UUID.randomUUID().toString(), familyId = familyId, title = "", createdBy = userId)

    /** CHR-9: how many events today (a busy day suggests moving long chores to tomorrow). */
    fun eventsToday(familyId: String) = repo.observeEvents(familyId).map { list ->
        val z = java.time.ZoneId.of("Asia/Jerusalem"); val d = java.time.LocalDate.now(z)
        repo.expand(list, d.atStartOfDay(z).toInstant().toEpochMilli(), d.plusDays(1).atStartOfDay(z).toInstant().toEpochMilli()).size
    }

    fun postponeToTomorrow(list: List<ChoreEntity>) = launchSafe {
        list.forEach { repo.saveChore(it.copy(nextDue = it.nextDue + 86_400_000L), city()) }
        _messages.tryEmit(UiMessage.Res(R.string.chores_postponed, list.size.toString()))
    }

    /** A family goal everyone earns points toward together (kind POINTS; saved = when it started). */
    fun pointGoals(familyId: String) = c.db.goals().observeForFamily(familyId).map { l -> l.filter { it.kind == "POINTS" && it.deletedAt == null } }
    fun completionsAll(familyId: String) = repo.observeCompletionsSince(familyId, 0L)
    fun savePointGoal(familyId: String, title: String, target: Int, reward: String) = launchSafe {
        c.db.goals().upsert(com.rimon.smartfamily.data.db.GoalEntity(id = UUID.randomUUID().toString(), familyId = familyId, title = title, kind = "POINTS",
            target = target.toDouble(), saved = System.currentTimeMillis().toDouble(), reward = reward))
        com.rimon.smartfamily.sync.SyncScheduler.requestSoon(getApplication())
    }
    fun finishPointGoal(g: com.rimon.smartfamily.data.db.GoalEntity) = launchSafe {
        c.db.goals().upsert(g.copy(done = true, updatedAt = System.currentTimeMillis(), dirty = true))
        com.rimon.smartfamily.sync.SyncScheduler.requestSoon(getApplication())
    }

    fun saveChore(ch: ChoreEntity, scheduleChanged: Boolean) = launchSafe {
        repo.saveChore(if (scheduleChanged) ch.copy(nextDue = 0L) else ch, city())
    }

    fun complete(ch: ChoreEntity, doneBy: String, needsApproval: Boolean) = launchSafe {
        val marked = repo.complete(ch.id, doneBy, needsApproval, city(), seen = ch.lastDoneAt ?: 0L)
        _messages.tryEmit(UiMessage.Res(if (marked) R.string.chores_done else R.string.rem_already))
    }

    fun snooze(id: String) = launchSafe { repo.snooze(id, 3) }
    fun deleteChore(id: String) = launchSafe {
        val before = c.db.chores().get(id)
        repo.deleteChore(id)
        if (before != null) Undo.offer(com.rimon.smartfamily.R.string.undo_deleted) { c.db.chores().upsert(before.copy(deletedAt = null, updatedAt = System.currentTimeMillis(), dirty = true)) }
    }
    fun approve(id: String) = launchSafe { repo.approveCompletion(id, uid()) }
    fun reject(id: String) = launchSafe {
        repo.rejectCompletion(id)
        Undo.offer(com.rimon.smartfamily.R.string.undo_rejected) { repo.restoreCompletion(id) }
    }
    fun rejectedCompletions(familyId: String) = repo.observeRejectedCompletions(familyId)
    fun restoreCompletion(id: String) = launchSafe { repo.restoreCompletion(id) }

    fun addTemplates(familyId: String, chosen: List<Pair<ChoreTemplate, String>>) = launchSafe {
        repo.addTemplates(familyId, uid(), chosen, city())
    }

    fun saveReward(familyId: String, title: String, cost: Int) = launchSafe {
        repo.saveReward(RewardEntity(id = UUID.randomUUID().toString(), familyId = familyId, title = title, cost = cost))
    }
    fun deleteReward(id: String) = launchSafe {
        val before = c.db.rewards().get(id)
        repo.deleteReward(id)
        if (before != null) Undo.offer(com.rimon.smartfamily.R.string.undo_deleted) { c.db.rewards().upsert(before.copy(deletedAt = null, updatedAt = System.currentTimeMillis(), dirty = true)) }
    }
    fun redeem(familyId: String, userId: String, reward: RewardEntity) = launchSafe { repo.redeem(familyId, userId, reward) }

    fun saveDate(d: FamilyDateEntity) = launchSafe { repo.saveDate(d) }
    fun deleteDate(id: String) = launchSafe {
        val before = c.db.familyDates().get(id)
        repo.deleteDate(id)
        if (before != null) Undo.offer(com.rimon.smartfamily.R.string.undo_deleted) { c.db.familyDates().upsert(before.copy(deletedAt = null, updatedAt = System.currentTimeMillis(), dirty = true)) }
    }
    fun saveEvent(e: EventEntity) = launchSafe { repo.saveEvent(e) }
    fun deleteEvent(id: String) = launchSafe {
        val before = c.db.events().get(id)
        repo.deleteEvent(id)
        if (before != null) Undo.offer(com.rimon.smartfamily.R.string.undo_deleted) { c.db.events().upsert(before.copy(deletedAt = null, updatedAt = System.currentTimeMillis(), dirty = true)) }
    }

    fun setCity(key: String) = launchSafe { c.settings.setZmanimCity(key) }
    fun setReminders(on: Boolean) = launchSafe { c.settings.setChoreReminders(on) }

    companion object {
        private const val FRI = 1 shl 5
        private const val THU = 1 shl 4
        private const val SUN_WED = (1 shl 0) or (1 shl 3)

        /** The built-in chores of spec section 12, with their string resources. */
        val templates: List<Pair<ChoreTemplate, Int>> = listOf(
            ChoreTemplate("laundry", Schedule.WEEKLY, weekdays = (1 shl 0) or (1 shl 2) or (1 shl 4), minutes = 10) to R.string.tpl_laundry,
            ChoreTemplate("toilets", Schedule.BEFORE_SHABBAT, hoursBeforeShabbat = 6, minutes = 20) to R.string.tpl_toilets,
            ChoreTemplate("rooms", Schedule.DAILY, minutes = 10) to R.string.tpl_rooms,
            ChoreTemplate("sheets", Schedule.EVERY_N_DAYS, intervalDays = 14, minutes = 20) to R.string.tpl_sheets,
            ChoreTemplate("floors", Schedule.WEEKLY, weekdays = THU or FRI, minutes = 30) to R.string.tpl_floors,
            ChoreTemplate("bins", Schedule.WEEKLY, weekdays = SUN_WED, minutes = 5) to R.string.tpl_bins,
            ChoreTemplate("dishes", Schedule.DAILY, minutes = 15) to R.string.tpl_dishes,
            ChoreTemplate("shop_shabbat", Schedule.WEEKLY, weekdays = THU, minutes = 60, category = "shabbat") to R.string.tpl_shop_shabbat,
            ChoreTemplate("cook", Schedule.BEFORE_SHABBAT, hoursBeforeShabbat = 8, minutes = 180, category = "shabbat") to R.string.tpl_cook,
            ChoreTemplate("table", Schedule.BEFORE_SHABBAT, hoursBeforeShabbat = 2, minutes = 15, category = "shabbat") to R.string.tpl_table,
            ChoreTemplate("showers", Schedule.BEFORE_SHABBAT, hoursBeforeShabbat = 2, minutes = 45, category = "shabbat") to R.string.tpl_showers,
            ChoreTemplate("timer", Schedule.BEFORE_SHABBAT, hoursBeforeShabbat = 1, minutes = 5, category = "shabbat") to R.string.tpl_timer,
            ChoreTemplate("hotplate", Schedule.BEFORE_SHABBAT, hoursBeforeShabbat = 1, minutes = 5, category = "shabbat") to R.string.tpl_hotplate,
            ChoreTemplate("candles", Schedule.BEFORE_SHABBAT, hoursBeforeShabbat = 1, minutes = 5, category = "shabbat") to R.string.tpl_candles,
        )
    }
}
