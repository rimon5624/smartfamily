package com.rimon.smartfamily.smart

import android.content.Context
import com.rimon.smartfamily.data.db.AppDatabase
import com.rimon.smartfamily.model.AppModule

/** 3.0: features that are switched on and hold nothing, so the app can offer to hide them. Hiding deletes nothing. */
object EmptyAreas {
    /** Tables that show a feature is in use, and an extra condition. Features that work without data (Shabbat times, parcels, prices, chat) are never offered. */
    private val TABLES: Map<AppModule, List<Pair<String, String>>> = mapOf(
        AppModule.SHOPPING to listOf("list_items" to "", "purchase_history" to ""), AppModule.INVENTORY to listOf("inventory_items" to ""), AppModule.APPLIANCES to listOf("appliances" to ""),
        AppModule.RECIPES to listOf("recipes" to "", "meal_plan_entries" to ""), AppModule.PACKED_MEALS to listOf("packed_meals" to ""), AppModule.CHORES to listOf("chores" to ""),
        AppModule.TRAVEL to listOf("trips" to ""), AppModule.CALENDAR to listOf("events" to "", "family_dates" to ""),
        AppModule.BUDGET to listOf("budget_entries" to "", "recurring_payments" to "", "mortgage_tracks" to "", "goals" to ""),
        AppModule.HOME_BOOK to listOf("home_entries" to "section != 'KNOWLEDGE'", "repairs" to "", "meter_readings" to "", "kit_items" to ""),
        AppModule.KNOWLEDGE to listOf("home_entries" to "section = 'KNOWLEDGE'"), AppModule.POLLS to listOf("polls" to ""),
        AppModule.KIDS to listOf("routine_steps" to "", "pocket_entries" to "", "growth_entries" to ""), AppModule.FAMILY to listOf("tree_people" to ""),
    )

    fun find(db: AppDatabase, familyId: String, on: Set<AppModule>): List<AppModule> = TABLES.filterKeys { it in on }.filterValues { list ->
        list.all { (t, where) ->
            // a table that cannot be read counts as "in use": never offer to hide by mistake
            runCatching {
                db.openHelper.readableDatabase.query("SELECT EXISTS(SELECT 1 FROM `$t` WHERE familyId = ? AND deletedAt IS NULL" + (if (where.isBlank()) "" else " AND $where") + ")", arrayOf(familyId))
                    .use { c -> c.moveToFirst() && c.getInt(0) == 0 }
            }.getOrDefault(false)
        }
    }.keys.sortedBy { it.ordinal }

    private fun prefs(c: Context) = c.getSharedPreferences("sf_home", Context.MODE_PRIVATE)
    /** "Not now" = a month of quiet. */
    fun later(c: Context) = prefs(c).edit().putLong("areas_until", System.currentTimeMillis() + 30 * 86_400_000L).apply()
    fun quiet(c: Context) = System.currentTimeMillis() < prefs(c).getLong("areas_until", 0L)
    var Context.amountsHidden: Boolean
        get() = prefs(this).getBoolean("amounts_hidden", false)
        set(v) { prefs(this).edit().putBoolean("amounts_hidden", v).apply() }
}
