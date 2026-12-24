package com.rimon.smartfamily.sync

import com.rimon.smartfamily.R
import com.rimon.smartfamily.data.db.AppDatabase
import com.rimon.smartfamily.security.KeystoreCrypto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One change the server refused: it is on this phone only. */
@Serializable
data class RejectedRow(val table: String, val pk: String, val key: String, val title: String, val at: Long, val error: String)

/**
 * 3.0: changes the server refused. Until now they were dropped in silence: the phone showed them, the rest of the family did not.
 * Now they are listed ("not saved for the family") with "Try again".
 */
class Rejected(private val crypto: KeystoreCrypto, private val db: AppDatabase) {
    private val ser = ListSerializer(RejectedRow.serializer())
    private val _rows = MutableStateFlow(runCatching { crypto.get(KEY)?.let { Json.decodeFromString(ser, it) } }.getOrNull().orEmpty())
    val rows = _rows.asStateFlow()

    @Synchronized private fun save(l: List<RejectedRow>) {
        if (l == _rows.value) return
        _rows.value = l
        runCatching { crypto.put(KEY, Json.encodeToString(ser, l)) }
    }

    fun add(table: String, pk: String, key: String, json: String, error: String) {
        if (table !in LABELS) return   // technical rows (chat keys, read marks…) mean nothing to the user
        val o = runCatching { Json.parseToJsonElement(json).let { if (it is JsonObject) it else (it as kotlinx.serialization.json.JsonArray)[0] as JsonObject } }.getOrNull()
        fun s(k: String) = (o?.get(k) as? JsonPrimitive)?.contentOrNull.orEmpty()
        val title = listOf("title", "name", "note", "question", "store", "category").map { s(it) }.firstOrNull { it.isNotBlank() }.orEmpty()
        save((_rows.value.filterNot { it.table == table && it.key == key } + RejectedRow(table, pk, key, title.take(80), System.currentTimeMillis(), error.take(300))).takeLast(100))
    }
    /** These rows reached the server after all. */
    fun arrived(table: String, keys: List<String>) {
        if (_rows.value.any { it.table == table && it.key in keys }) save(_rows.value.filterNot { it.table == table && it.key in keys })
    }
    /** Marks the row as changed, so the next sync sends it again. */
    fun retry(r: RejectedRow) {
        if (r.table !in LABELS || r.pk !in setOf("id", "code")) return
        db.openHelper.writableDatabase.execSQL("UPDATE `${r.table}` SET dirty = 1 WHERE `${r.pk}` = ?", arrayOf(r.key))
    }
    fun dismiss(r: RejectedRow) = save(_rows.value - r)

    companion object {
        private const val KEY = "sync_rejected"
        /** Synced tables a person knows by name. */
        val LABELS = mapOf(
            "budget_entries" to R.string.mod_budget, "budget_limits" to R.string.mod_budget, "recurring_payments" to R.string.money_bills, "planned_expenses" to R.string.sec_planned,
            "mortgage_tracks" to R.string.sec_mortgage, "income_sources" to R.string.sec_income, "goals" to R.string.money_goals, "pocket_entries" to R.string.money_pocket, "split_expenses" to R.string.money_splits,
            "list_items" to R.string.mod_shopping, "shopping_lists" to R.string.mod_shopping, "inventory_items" to R.string.mod_inventory, "chores" to R.string.mod_chores, "rewards" to R.string.sec_points,
            "events" to R.string.mod_calendar, "family_dates" to R.string.mod_calendar, "recipes" to R.string.mod_recipes, "meal_plan_entries" to R.string.sec_menu, "packed_meals" to R.string.mod_packed,
            "appliances" to R.string.mod_appliances, "parcels" to R.string.mod_parcels, "trips" to R.string.mod_travel, "trip_items" to R.string.mod_travel, "home_entries" to R.string.mod_homebook,
            "repairs" to R.string.hx_repairs, "kit_items" to R.string.hx_kits, "polls" to R.string.mod_polls, "tree_people" to R.string.mod_family,
        )
    }
}
