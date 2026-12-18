package com.noop.data

import android.content.Context
import com.noop.analytics.SleepTrim
import org.json.JSONArray
import org.json.JSONObject

/**
 * Keeps the wearer's recent bed/wake corrections and publishes the learned trim to [SleepTrim.current]
 * (Android-only, Boop). One entry per corrected night, keyed by the night's immutable detected start, so
 * re-editing the same night refines its sample instead of adding a second one.
 */
object SleepTrimStore {
    private const val PREFS = "noop_sleeptrim"
    private const val KEY_ENTRIES = "entries"

    private data class Entry(
        val key: Long, val detStart: Long, val detEnd: Long,
        val appliedOnset: Long, val appliedWake: Long,
        val sample: SleepTrim.Sample, val savedAt: Long,
    )

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Load the stored corrections and publish the learned trim. Call once at startup. */
    fun init(ctx: Context) {
        SleepTrim.current = SleepTrim.learned(entries(ctx).map { it.sample })
    }

    fun trim(): SleepTrim.Trim = SleepTrim.current

    fun correctionCount(ctx: Context): Int = entries(ctx).size

    /**
     * Bank a hand correction of a night. [group] is the night's stored fragments BEFORE the edit. A
     * night that was already hand-edited before this feature existed has lost its detected wake, so it
     * is only learned from when this store saw its first edit.
     */
    fun record(ctx: Context, group: List<SleepSession>, newStart: Long, newEnd: Long) {
        if (group.isEmpty()) return
        val key = group.minOf { it.startTs }
        val all = entries(ctx).toMutableList()
        val existing = all.firstOrNull { it.key == key }
        val base = existing ?: run {
            if (group.any { it.userEdited }) return
            val t = SleepTrim.current
            Entry(
                key = key, detStart = group.minOf { it.effectiveStartTs }, detEnd = group.maxOf { it.endTs },
                appliedOnset = t.onsetS, appliedWake = t.wakeS,
                sample = SleepTrim.Sample(0, 0), savedAt = 0,
            )
        }
        val sample = SleepTrim.sampleFor(
            base.detStart, base.detEnd, newStart, newEnd,
            SleepTrim.Trim(base.appliedOnset, base.appliedWake),
        ) ?: return
        all.removeAll { it.key == key }
        all.add(base.copy(sample = sample, savedAt = System.currentTimeMillis()))
        val kept = all.sortedBy { it.savedAt }.takeLast(SleepTrim.MAX_SAMPLES)
        save(ctx, kept)
        SleepTrim.current = SleepTrim.learned(kept.map { it.sample })
    }

    /** Forget every correction and stop trimming. */
    fun reset(ctx: Context) {
        prefs(ctx).edit().remove(KEY_ENTRIES).apply()
        SleepTrim.current = SleepTrim.NONE
    }

    private fun entries(ctx: Context): List<Entry> {
        val raw = prefs(ctx).getString(KEY_ENTRIES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Entry(
                    key = o.getLong("key"), detStart = o.getLong("detStart"), detEnd = o.getLong("detEnd"),
                    appliedOnset = o.optLong("appliedOnset"), appliedWake = o.optLong("appliedWake"),
                    sample = SleepTrim.Sample(o.getLong("onset"), o.getLong("wake")),
                    savedAt = o.optLong("savedAt"),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun save(ctx: Context, list: List<Entry>) {
        val arr = JSONArray()
        for (e in list) {
            arr.put(
                JSONObject()
                    .put("key", e.key).put("detStart", e.detStart).put("detEnd", e.detEnd)
                    .put("appliedOnset", e.appliedOnset).put("appliedWake", e.appliedWake)
                    .put("onset", e.sample.onsetS).put("wake", e.sample.wakeS)
                    .put("savedAt", e.savedAt),
            )
        }
        prefs(ctx).edit().putString(KEY_ENTRIES, arr.toString()).apply()
    }
}
