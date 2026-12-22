package com.rimon.smartfamily.smart

import android.content.SharedPreferences
import org.json.JSONObject

/**
 * 2.8: which reminders were already shown, each with the time it was shown. Old ones are dropped by age only —
 * the list used to be cut by count in no particular order, so a reminder of today could be forgotten and shown again.
 */
class SentLog private constructor(private val p: SharedPreferences, private val name: String, private val map: MutableMap<String, Long>) {
    operator fun contains(key: String) = key in map
    operator fun plusAssign(key: String) { map[key] = System.currentTimeMillis() }
    fun save(keepDays: Int = 120) {
        val from = System.currentTimeMillis() - keepDays * 86_400_000L
        val o = JSONObject()
        map.filterValues { it >= from }.forEach { (k, v) -> o.put(k, v) }
        p.edit().putString("${name}_log", o.toString()).remove(name).apply()
    }

    companion object {
        /** [name] is also the key of the old set (before 2.8): what it holds counts as shown now. */
        fun load(p: SharedPreferences, name: String, convert: (String) -> String = { it }): SentLog {
            val m = HashMap<String, Long>()
            runCatching { p.getString("${name}_log", null)?.let { t -> JSONObject(t).let { o -> o.keys().forEach { k -> m[k] = o.getLong(k) } } } }
            runCatching { p.getStringSet(name, null)?.forEach { m.putIfAbsent(convert(it), System.currentTimeMillis()) } }
            return SentLog(p, name, m)
        }
    }
}
