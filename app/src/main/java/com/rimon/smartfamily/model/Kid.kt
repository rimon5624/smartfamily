package com.rimon.smartfamily.model

import androidx.annotation.StringRes
import com.rimon.smartfamily.R
import com.rimon.smartfamily.data.db.KidProfileEntity

/** 3.2: the tabs a child can have. Everything else that is opened appears under "more". */
enum class KidTab(val key: String, val module: AppModule, @StringRes val title: Int) {
    CHAT("chat", AppModule.CHAT, R.string.kd_tab_chat),
    TASKS("tasks", AppModule.CHORES, R.string.kd_tab_tasks),
    ROUTINE("routine", AppModule.KIDS, R.string.kd_tab_routine),
    CALENDAR("calendar", AppModule.CALENDAR, R.string.kd_tab_calendar),
    SHOPPING("shopping", AppModule.SHOPPING, R.string.kd_tab_shopping);

    companion object { fun byKey(k: String) = entries.firstOrNull { it.key == k } }
}

/** What is open for one child: chosen by the parents, enforced by the server (sf_child_ok), and followed by the app. */
data class KidAccess(val modules: Set<AppModule>, val tabs: List<KidTab>, val first: KidTab?, val kidView: Boolean, val small: Boolean, val color: String, val avatar: String, val installs: Boolean = false) {
    companion object {
        val DEFAULT_MODULES = listOf(AppModule.CHAT, AppModule.CHORES, AppModule.KIDS, AppModule.CALENDAR, AppModule.SHOPPING)
        /** Areas with the parents' own information: closed at first, and marked in the parents' screen. */
        val SENSITIVE = setOf(AppModule.BUDGET, AppModule.HOME_BOOK, AppModule.KNOWLEDGE, AppModule.PARCELS)

        fun modulesOf(csv: String) = csv.split(',').mapNotNull { AppModule.fromKey(it.trim()) }.toSet()
        fun order(csv: String): List<KidTab> { val s = csv.split(',').mapNotNull { KidTab.byKey(it.trim()) }.distinct(); return s + KidTab.entries.filter { it !in s } }

        /** [on]: what is on for this member (the family's switches and the child's together). */
        fun of(p: KidProfileEntity?, on: Set<AppModule>): KidAccess {
            val k = p ?: KidProfileEntity(id = "", familyId = "")
            val tabs = order(k.navOrder).filter { it.module in on }
            return KidAccess(on, tabs, tabs.firstOrNull { it.key == k.firstScreen } ?: tabs.firstOrNull(), k.view != "REGULAR", k.age != "BIG", k.color, k.avatar, k.installs)
        }

        /** The regular screens for a child: the same tabs, as areas of the regular bar. */
        fun regularOrder(tabs: List<KidTab>): List<String> = (tabs.map { when (it) {
            KidTab.CHAT -> NavItems.CHAT; KidTab.TASKS, KidTab.ROUTINE -> "tasks"; KidTab.CALENDAR -> "calendar"; KidTab.SHOPPING -> "food" } } +
            Hub.entries.map { it.key }).distinct()

        /** Which synced tables belong to which feature — the same list as in the server's migration 0022. */
        val TABLES: Map<AppModule, List<String>> = mapOf(
            AppModule.CHORES to listOf("chores", "chore_completions", "points_entries", "rewards"),
            AppModule.KIDS to listOf("routine_steps", "routine_checks", "growth_entries"),
            AppModule.CALENDAR to listOf("family_dates", "events"),
            AppModule.RECIPES to listOf("recipes", "recipe_ratings", "meal_plan_entries"),
            AppModule.PACKED_MEALS to listOf("meal_profiles", "packed_meals"),
            AppModule.APPLIANCES to listOf("appliances", "laundry_presets"),
            AppModule.CHAT to listOf("chats", "chat_keys", "chat_messages", "chat_reactions", "chat_reads"),
            AppModule.TRAVEL to listOf("trips", "trip_items", "kit_items"),
            AppModule.BUDGET to listOf("budget_entries", "budget_limits", "recurring_payments", "pocket_entries", "goals", "split_expenses",
                "planned_expenses", "mortgage_tracks", "income_sources"),
            AppModule.HOME_BOOK to listOf("repairs", "meter_readings"),
            AppModule.POLLS to listOf("polls", "poll_votes"),
            AppModule.FAMILY to listOf("tree_people"),
            AppModule.PARCELS to listOf("parcels"),
            AppModule.SHOPPING to listOf("shopping_lists", "list_items", "purchase_history"),
            AppModule.INVENTORY to listOf("inventory_items"),
        )
    }
}
