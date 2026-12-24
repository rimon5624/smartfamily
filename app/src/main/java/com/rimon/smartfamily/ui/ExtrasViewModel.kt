package com.rimon.smartfamily.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rimon.smartfamily.R
import com.rimon.smartfamily.SmartFamilyApp
import com.rimon.smartfamily.data.db.BudgetEntryEntity
import com.rimon.smartfamily.data.db.HomeEntryEntity
import com.rimon.smartfamily.data.db.PollEntity
import com.rimon.smartfamily.data.db.TripEntity
import com.rimon.smartfamily.data.db.TripItemEntity
import com.rimon.smartfamily.data.repo.PackingLists
import com.rimon.smartfamily.data.repo.Place
import com.rimon.smartfamily.smart.AiNotConfiguredException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale

class ExtrasViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as SmartFamilyApp).container
    private val repo = c.extras
    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 4)
    val messages = _messages.asSharedFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _places = MutableStateFlow<List<Place>>(emptyList())
    val places = _places.asStateFlow()

    private fun launchSafe(block: suspend () -> Unit) = viewModelScope.launch {
        _busy.value = true
        try { block() }
        catch (e: AiNotConfiguredException) { _messages.tryEmit(UiMessage.Res(R.string.ai_needed)) }
        catch (e: Exception) { _messages.tryEmit(UiMessage.Text(e.message ?: e.javaClass.simpleName)) }
        finally { _busy.value = false }
    }
    private suspend fun uid() = c.settings.current().userId
    private val hebrew get() = getApplication<Application>().resources.configuration.locales[0].language.let { it == "iw" || it == "he" }

    fun members(familyId: String) = c.families.observeMembers(familyId)

    // ---------- travel ----------
    fun trips(familyId: String) = repo.trips(familyId)
    fun trip(id: String) = repo.trip(id)
    fun tripItems(id: String) = repo.tripItems(id)

    fun searchPlace(q: String) = launchSafe { _places.value = if (q.isBlank()) emptyList() else repo.meteo.search(q, if (hebrew) "he" else "en") }

    fun createTrip(familyId: String, title: String, place: Place?, start: String, end: String, kinds: Set<String>, travelers: List<String>, onCreated: (String) -> Unit) = launchSafe {
        val t = TripEntity(
            id = repo.newId(), familyId = familyId, title = title.trim(), destination = place?.let { "${it.name}, ${it.country}" }.orEmpty(),
            lat = place?.lat ?: 0.0, lon = place?.lon ?: 0.0, startDate = start, endDate = end,
            kinds = kinds.joinToString(","), travelers = travelers.joinToString(","), createdBy = uid(),
        )
        repo.saveTrip(t)
        generate(t)
        // TRV-4: abroad → a reminder to check passports (no ID numbers are stored)
        if ("ABROAD" in kinds) runCatching {
            val start = java.time.LocalDate.parse(start)
            val remind = start.minusDays(60).let { if (it.isBefore(java.time.LocalDate.now())) java.time.LocalDate.now() else it }
            val at = com.rimon.smartfamily.smart.JewishDays.startMs(remind) + 19 * 3_600_000L
            c.homeLife.saveEvent(com.rimon.smartfamily.data.db.EventEntity(id = repo.newId(), familyId = familyId,
                title = getApplication<Application>().getString(R.string.trip_check_passports, t.title), startAt = at, endAt = at + 1_800_000L, ownerId = uid(), source = "trip:" + t.id))
        }
        onCreated(t.id)
    }

    /** Builds the packing list from trip type, travellers, days and the free Open-Meteo forecast. */
    fun regenerate(t: TripEntity) = launchSafe { generate(t) }

    private suspend fun generate(t: TripEntity) {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val days = runCatching { ((fmt.parse(t.endDate)!!.time - fmt.parse(t.startDate)!!.time) / 86_400_000L).toInt() + 1 }.getOrDefault(2)
        val weather = if (t.lat != 0.0 || t.lon != 0.0) runCatching { repo.meteo.forecast(t.lat, t.lon, t.startDate, t.endDate) }.getOrNull() else null
        val summary = weather?.let { "%.0f°–%.0f° · ☔ %d%%".format(it.minC, it.maxC, it.rainChance) }.orEmpty()
        val updated = if (summary.isNotEmpty()) t.copy(weather = summary) else t
        if (summary.isNotEmpty()) repo.saveTrip(updated)
        val n = t.travelers.split(',').count { it.isNotBlank() }
        // TRV-5: what we forgot last time is always added; what we never used is left out
        val kits = c.db.kitItems().observeForFamily(t.familyId).first()
        val always = kits.filter { it.kit == "TRIP_ALWAYS" }.map { Triple(it.title, "general", it.qty) }
        val skip = kits.filter { it.kit == "TRIP_SKIP" }.map { it.title.lowercase() }.toSet()
        repo.addItems(updated, (PackingLists.build(t.kinds.split(',').filter { it.isNotBlank() }.toSet(), weather, n, days, hebrew) + always).filter { it.first.lowercase() !in skip })
        _messages.tryEmit(UiMessage.Res(if (weather == null) R.string.trip_generated_no_weather else R.string.trip_generated))
    }

    fun addItem(t: TripEntity, title: String, ownerId: String) = launchSafe {
        repo.saveItem(TripItemEntity(id = repo.newId(), familyId = t.familyId, tripId = t.id, title = title.trim(), ownerId = ownerId, sort = 999))
    }
    fun togglePacked(i: TripItemEntity) = launchSafe { repo.saveItem(i.copy(packed = !i.packed, packedBy = if (!i.packed) uid() else "")) }
    fun deleteItem(i: TripItemEntity) = launchSafe { repo.deleteItem(i); Undo.offer(com.rimon.smartfamily.R.string.undo_deleted) { c.db.tripItems().upsert(i.copy(deletedAt = null, updatedAt = System.currentTimeMillis(), dirty = true)) } }
    fun resetPacked(t: TripEntity) = launchSafe { repo.resetPacked(t.id) }
    fun deleteTrip(t: TripEntity) = launchSafe { repo.deleteTrip(t) }
    /** TRV-5 learning: "we forgot it" → always pack; "never used" → stop suggesting. */
    fun learn(i: TripItemEntity, always: Boolean) = launchSafe {
        c.db.kitItems().upsert(com.rimon.smartfamily.data.db.KitItemEntity(id = repo.newId(), familyId = i.familyId, kit = if (always) "TRIP_ALWAYS" else "TRIP_SKIP", title = i.title, qty = i.qty))
        if (!always) repo.deleteItem(i)
        _messages.tryEmit(UiMessage.Res(if (always) R.string.trip_learn_always_done else R.string.trip_learn_skip_done))
    }

    // ---------- budget ----------
    fun month(familyId: String, year: Int, month: Int) = repo.month(familyId, year, month)
    fun limits(familyId: String) = repo.limits(familyId)
    /** BUD-2: after an expense, warn at 80% and 100% of that category's monthly limit. */
    fun saveEntry(e: BudgetEntryEntity) = launchSafe {
        repo.saveEntry(e)
        if (e.kind != "EXPENSE") return@launchSafe
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = e.date }
        val spent = repo.month(e.familyId, cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH)).first()
            .filter { it.kind == "EXPENSE" && com.rimon.smartfamily.ui.screens.mainCat(it.category) == com.rimon.smartfamily.ui.screens.mainCat(e.category) }.sumOf { it.amount }
        val limits = repo.limits(e.familyId).first()
        val limit = limits.firstOrNull { it.category == com.rimon.smartfamily.ui.screens.mainCat(e.category) }?.monthly ?: 0.0
        val pct = if (limit > 0) (spent / limit * 100).toInt() else 0
        if (pct >= 100) _messages.tryEmit(UiMessage.Res(R.string.budget_over, "$pct"))
        else if (pct >= 80) _messages.tryEmit(UiMessage.Res(R.string.budget_near, "$pct"))
        else {
            // 2.7: the overall monthly cap
            val total = limits.firstOrNull { it.category == "total" }?.monthly ?: 0.0
            if (total <= 0) return@launchSafe
            val all = repo.month(e.familyId, cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH)).first().filter { it.kind == "EXPENSE" }.sumOf { it.amount }
            val tp = (all / total * 100).toInt()
            if (tp >= 100) _messages.tryEmit(UiMessage.Res(R.string.budget_total_over, "$tp"))
            else if (tp >= 80) _messages.tryEmit(UiMessage.Res(R.string.budget_total_near, "$tp"))
        }
    }

    /** 2.9: this month's mortgage is written when its day has come; the rates it needs are refreshed. */
    fun refreshMortgage() = launchSafe {
        val app = getApplication<Application>()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.rimon.smartfamily.smart.Mortgage.record(app)
            com.rimon.smartfamily.smart.Rates.refresh(app)
            com.rimon.smartfamily.smart.Mortgage.record(app)
        }
        ratesTick.value++
    }
    /** Changes when the rates were read again. */
    val ratesTick = kotlinx.coroutines.flow.MutableStateFlow(0)
    fun bills(familyId: String) = c.db.recurringPayments().observeForFamily(familyId)
    fun tracks(familyId: String) = c.db.mortgageTracks().observeForFamily(familyId)
    /** 3.1: one answer sorts all the entries of a business, and is remembered for its next charges. */
    fun sortEntries(items: List<BudgetEntryEntity>, name: String, category: String) = launchSafe {
        items.forEach { e -> c.db.budgetEntrys().get(e.id)?.takeIf { it.deletedAt == null }?.let { repo.saveEntry(it.copy(category = category)) } }
        com.rimon.smartfamily.smart.CardSpend.learn(getApplication(), name, category)
    }
    fun incomeSources(familyId: String) = c.db.incomeSources().observeForFamily(familyId)
    fun toFinance(list: List<BudgetEntryEntity>) = list.filter { it.deletedAt == null }.map {
        com.rimon.smartfamily.smart.Finance.Entry(it.amount, it.category, it.note, java.time.Instant.ofEpochMilli(it.date).atZone(java.time.ZoneId.systemDefault()).toLocalDate(),
            it.kind == "INCOME", it.monthly, it.forMonth, it.payer, it.untilMonth)
    }
    fun plannedItems(familyId: String) = c.db.plannedExpenses().observeForFamily(familyId)

    fun allBudget(familyId: String) = c.db.budgetEntrys().observeForFamily(familyId)

    /** SHP-15 / BUD-1: a receipt photo becomes a budget expense and purchase history (Gemini free tier). */
    fun receipt(familyId: String, uri: android.net.Uri) = launchSafe {
        val t = c.gemini.askWithImage(getApplication(), uri,
            "This is a shop receipt (often Hebrew). Answer only JSON: {\"store\":string,\"date\":\"yyyy-MM-dd\" or \"\",\"total\":number,\"category\":one of [food,home,health,beauty,clothes,kids,education,car,pets,gifts,fun,other] by what was bought,\"items\":[{\"name\":string,\"price\":number,\"qty\":number}]}")
        val o = runCatching { kotlinx.serialization.json.Json { ignoreUnknownKeys = true; isLenient = true }.parseToJsonElement(t.substringAfter("```json").substringAfter("```").substringBefore("```").trim().ifBlank { t }) as kotlinx.serialization.json.JsonObject }.getOrNull()
            ?: return@launchSafe _messages.tryEmit(UiMessage.Res(R.string.receipt_failed)).let { }
        fun str(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
        val total = str("total").toDoubleOrNull() ?: 0.0
        val date = runCatching { java.time.LocalDate.parse(str("date")) }.getOrNull()?.let { com.rimon.smartfamily.smart.JewishDays.startMs(it) + 12 * 3_600_000L } ?: System.currentTimeMillis()
        val uid = c.settings.current().userId
        val added = total <= 0 || saveReceipt(familyId, str("store"), str("category"), total, date)
        val items = (o["items"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { (it as? kotlinx.serialization.json.JsonObject)?.let { j -> (j["name"] as? kotlinx.serialization.json.JsonPrimitive)?.content } }
        c.shopping.recordPurchases(familyId, items, uid, date)
        if (added) _messages.tryEmit(UiMessage.Res(R.string.receipt_saved, String.format("%.0f", total)))
    }

    /**
     * 2.9: one expense for a receipt, in the category of the shop (a fixed name / learned category first, then what the reader said).
     * If the purchase is in the budget already (from the card's SMS, or typed) nothing is added — with "Add anyway". Returns whether it was added.
     */
    suspend fun saveReceipt(familyId: String, store: String, read: String, total: Double, date: Long): Boolean {
        val app = getApplication<Application>()
        val uid = uid()
        com.rimon.smartfamily.smart.CardSpend.load(app)
        val alias = com.rimon.smartfamily.smart.CardSpend.aliases.value.firstOrNull { it.contains.isNotBlank() && store.contains(it.contains.trim(), true) }
        val name = alias?.name ?: store
        val category = alias?.category?.ifBlank { null } ?: com.rimon.smartfamily.smart.CardSmsParser.categoryOf(name, com.rimon.smartfamily.smart.CardSpend.learned(app)).takeIf { it != "other" }
            ?: read.trim().lowercase().takeIf { r -> r != "salary" && com.rimon.smartfamily.ui.screens.BUDGET_CATS.any { it.first == r } } ?: "other"
        val e = BudgetEntryEntity(id = com.rimon.smartfamily.smart.CardSpend.RECEIPT + repo.newId(), familyId = familyId, amount = total, category = category,
            note = name.ifBlank { app.getString(R.string.receipt_note) }, date = date, payer = uid, createdBy = uid)
        if (c.db.budgetEntrys().allForFamily(familyId).any { com.rimon.smartfamily.smart.CardSpend.samePurchase(it, total, date) }) {
            // no "rc-" here: the SMS of the other purchase was already used
            Undo.offer(R.string.receipt_there, R.string.receipt_add_anyway) { repo.saveEntry(e.copy(id = repo.newId())) }
            return false
        }
        repo.saveEntry(e)
        return true
    }

    /** BUD-3: export a month to CSV (opens in Excel / Google Sheets). */
    fun exportCsv(uri: android.net.Uri, entries: List<BudgetEntryEntity>) = launchSafe {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
        val csv = buildString {
            append('\uFEFF') // so Excel opens Hebrew correctly
            append("date,kind,category,amount,description,monthly\n")
            entries.forEach { e -> append("${fmt.format(java.util.Date(e.date))},${e.kind},${e.category},${e.amount},${q(e.note)},${e.monthly}\n") }
        }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use { it.write(csv.toByteArray()) }
        }
        _messages.tryEmit(UiMessage.Res(R.string.budget_exported))
    }
    fun newEntry(familyId: String, userId: String, date: Long) =
        BudgetEntryEntity(id = repo.newId(), familyId = familyId, amount = 0.0, date = date, payer = userId, createdBy = userId)
    fun deleteEntry(e: BudgetEntryEntity) = launchSafe { repo.deleteEntry(e); Undo.offer(com.rimon.smartfamily.R.string.undo_deleted) { c.db.budgetEntrys().upsert(e.copy(deletedAt = null, updatedAt = System.currentTimeMillis(), dirty = true)) } }
    fun setLimit(familyId: String, category: String, monthly: Double) = launchSafe { repo.setLimit(familyId, category, monthly) }

    // ---------- home book & knowledge ----------
    fun section(familyId: String, section: String) = repo.section(familyId, section)
    fun newHomeEntry(familyId: String, userId: String, section: String) =
        HomeEntryEntity(id = repo.newId(), familyId = familyId, section = section, kind = if (section == "HOME") "CONTACT" else "HOWTO", title = "", createdBy = userId)
    fun saveHomeEntry(e: HomeEntryEntity) = launchSafe { repo.saveHomeEntry(e) }
    fun deleteHomeEntry(e: HomeEntryEntity) = launchSafe { repo.deleteHomeEntry(e); Undo.offer(com.rimon.smartfamily.R.string.undo_deleted) { c.db.homeEntrys().upsert(e.copy(deletedAt = null, updatedAt = System.currentTimeMillis(), dirty = true)) } }

    /** Saves a secret note (Wi-Fi password, door code) encrypted for the family (KNW-2). */
    fun saveSecret(e: HomeEntryEntity, secret: String) = launchSafe {
        // 2.2: never stored in plain text — without the family key nothing is saved
        val enc = c.chat.encryptForFamily(e.familyId, secret)
        if (enc == null) { _messages.tryEmit(UiMessage.Res(R.string.secret_needs_chat)); return@launchSafe }
        repo.saveHomeEntry(e.copy(body = enc))
    }
    suspend fun openSecret(body: String): String? = runCatching { c.chat.decryptNote(body) }.getOrNull()

    /** Knowledge box: ask Gemini to write a short family how-to from a rough note (optional, free tier). */
    fun polish(e: HomeEntryEntity, onDone: (String) -> Unit) = launchSafe {
        val lang = if (hebrew) "Hebrew" else "English"
        onDone(c.gemini.ask("Rewrite this family household note as a short clear how-to in $lang, numbered steps, no intro. Title: ${e.title}\n\n${e.body}").trim())
    }

    // ---------- polls ----------
    fun polls(familyId: String) = repo.polls(familyId)
    fun votes(familyId: String) = repo.votes(familyId)
    fun createPoll(familyId: String, question: String, options: List<String>, multi: Boolean, anonymous: Boolean, closesAt: Long) = launchSafe {
        repo.savePoll(PollEntity(id = repo.newId(), familyId = familyId, question = question.trim(), options = options.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n"),
            multi = multi, anonymous = anonymous, closesAt = closesAt, createdBy = uid()))
    }
    fun vote(p: PollEntity, choice: Int) = launchSafe {
        if (p.closed || (p.closesAt in 1 until System.currentTimeMillis())) return@launchSafe _messages.tryEmit(UiMessage.Res(R.string.poll_closed)).let { }
        repo.vote(p, uid(), choice)
    }
    fun closePoll(p: PollEntity) = launchSafe { repo.savePoll(p.copy(closed = true)) }

    /** POL-2: the winning option goes onto the family's main shopping list. */
    fun pollToShopping(p: PollEntity, text: String) = launchSafe {
        val me = c.settings.current().userId
        val list = c.db.lists().observe(p.familyId, false).first().firstOrNull { it.deletedAt == null }
            ?: c.shopping.createList(p.familyId, getApplication<android.app.Application>().getString(R.string.shop_default_list), me)
        c.shopping.addItems(list.id, listOf(com.rimon.smartfamily.model.ItemDraft(text)), me)
        _messages.tryEmit(UiMessage.Res(R.string.poll_sent_shopping, text))
    }

    /** POL-2: "what's for dinner" → the meal plan on the chosen day. */
    fun pollToMeal(p: PollEntity, text: String, date: String, slot: String = "dinner") = launchSafe {
        val recipe = c.db.recipes().observeForFamily(p.familyId).first().firstOrNull { it.deletedAt == null && it.title.trim().equals(text.trim(), true) }
        c.db.mealPlanEntrys().upsert(com.rimon.smartfamily.data.db.MealPlanEntryEntity(id = repo.newId(), familyId = p.familyId, date = date, slot = slot,
            recipeId = recipe?.id, title = if (recipe == null) text else ""))
        com.rimon.smartfamily.sync.SyncScheduler.requestSoon(getApplication())
        _messages.tryEmit(UiMessage.Res(R.string.poll_sent_meal, text))
    }
    fun deletePoll(p: PollEntity) = launchSafe { repo.deletePoll(p); Undo.offer(com.rimon.smartfamily.R.string.undo_deleted) { c.db.polls().upsert(p.copy(deletedAt = null, updatedAt = System.currentTimeMillis(), dirty = true)) } }
}
