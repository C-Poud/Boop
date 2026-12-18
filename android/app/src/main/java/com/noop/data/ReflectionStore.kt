package com.noop.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Daily written reflections for the Journal (Android-only, Boop): short free-text answers to prompts
 * like "What did you learn today?". Kept apart from the yes/no journal table on purpose, so free text
 * never reaches the behaviour-effects engine (which treats every journal question as a behaviour).
 * Stored in SharedPreferences as JSON keyed by local day (yyyy-MM-dd); rides in `.noopbak` backups as
 * `reflections.json`.
 */
object ReflectionStore {

    /** One prompt. [key] is stored; the label is UI text and can change without losing data. */
    enum class Prompt(val key: String, val label: String, val hint: String) {
        LEARNED("learned", "What did you learn today?", "A fact, a skill, something about yourself"),
        WENT_WELL("wentWell", "What went well?", "One win, however small"),
        GRATEFUL("grateful", "What are you grateful for?", "A person, a moment, a thing"),
        NOTE("note", "Anything else about today?", "How you felt, what happened"),
    }

    data class Entry(val day: String, val answers: Map<String, String>) {
        fun text(p: Prompt): String = answers[p.key].orEmpty()
        val isEmpty: Boolean get() = answers.values.all { it.isBlank() }
    }

    private const val PREFS = "noop_reflections"
    private const val KEY = "byDay"
    const val BACKUP_ENTRY_NAME = "reflections.json"
    private const val BACKUP_FORMAT = 1
    const val MAX_LENGTH = 1000

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun all(ctx: Context): Map<String, Entry> = decode(prefs(ctx).getString(KEY, null))

    fun forDay(ctx: Context, day: String): Entry = all(ctx)[day] ?: Entry(day, emptyMap())

    /** Newest-first days that have at least one non-blank answer. */
    fun recent(ctx: Context, limit: Int = 7): List<Entry> =
        all(ctx).values.filter { !it.isEmpty }.sortedByDescending { it.day }.take(limit)

    /** Save one prompt's answer for [day]; a blank answer removes it. */
    @Synchronized
    fun save(ctx: Context, day: String, prompt: Prompt, text: String) {
        val map = all(ctx).toMutableMap()
        val answers = (map[day]?.answers ?: emptyMap()).toMutableMap()
        val clean = text.take(MAX_LENGTH)
        if (clean.isBlank()) answers.remove(prompt.key) else answers[prompt.key] = clean
        if (answers.isEmpty()) map.remove(day) else map[day] = Entry(day, answers)
        prefs(ctx).edit().putString(KEY, encode(map.values)).apply()
    }

    fun exportJson(ctx: Context): String =
        JSONObject().put("version", BACKUP_FORMAT).put("days", JSONArray(encode(all(ctx).values))).toString()

    /** Replace all reflections with a backup's entry. Returns the day count, or null when rejected. */
    @Synchronized
    fun replaceAllFromJson(ctx: Context, json: String): Int? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        if (root.optInt("version", -1) !in 1..BACKUP_FORMAT) return null
        val arr = root.optJSONArray("days") ?: return null
        val map = decode(arr.toString())
        prefs(ctx).edit().putString(KEY, encode(map.values)).apply()
        return map.size
    }

    internal fun encode(entries: Collection<Entry>): String = JSONArray().apply {
        for (e in entries.sortedBy { it.day }) {
            val a = JSONObject()
            for ((k, v) in e.answers) if (v.isNotBlank()) a.put(k, v)
            put(JSONObject().put("day", e.day).put("a", a))
        }
    }.toString()

    internal fun decode(raw: String?): Map<String, Entry> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val day = o.optString("day").takeIf { it.length == 10 } ?: return@mapNotNull null
                val a = o.optJSONObject("a") ?: JSONObject()
                val answers = a.keys().asSequence().associateWith { a.optString(it) }.filterValues { it.isNotBlank() }
                Entry(day, answers)
            }.associateBy { it.day }
        }.getOrDefault(emptyMap())
    }
}
