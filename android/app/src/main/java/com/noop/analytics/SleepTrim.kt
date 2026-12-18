package com.noop.analytics

/**
 * Personal sleep-edge trim, learned from the wearer's own bed/wake corrections (Android-only, Boop).
 *
 * Wrist detection tends to count quiet lying-awake time at both ends of a night as sleep. Each time the
 * wearer hand-corrects a night, the correction (how much later they really fell asleep, how much earlier
 * they really woke) is banked as a [Sample]. [learned] turns the recent samples into a [Trim] that the
 * detector applies to future nights: the onset of a night moves later by [Trim.onsetS] and its final
 * wake moves earlier by [Trim.wakeS].
 *
 * Deliberately conservative: only trims (never extends a night), caps the trim per side, needs three
 * corrections before the full cap applies, and never cuts a night below [MIN_KEEP_FRACTION] of its span.
 */
object SleepTrim {

    data class Trim(val onsetS: Long, val wakeS: Long) {
        val isZero: Boolean get() = onsetS <= 0L && wakeS <= 0L
    }

    /** One correction, as seconds relative to the RAW (untrimmed) detection: positive onset = fell asleep
     *  later than detected, positive wake = woke earlier than detected. */
    data class Sample(val onsetS: Long, val wakeS: Long)

    val NONE = Trim(0L, 0L)

    /** Cap per side once there are at least [FULL_CAP_SAMPLES] corrections. */
    const val MAX_TRIM_S = 60L * 60L
    /** Cap per side with fewer corrections, so one odd night cannot over-trim. */
    const val EARLY_TRIM_S = 30L * 60L
    const val FULL_CAP_SAMPLES = 3
    /** A correction larger than this is a different kind of fix (a split or misplaced night), not edge noise. */
    const val MAX_SAMPLE_S = 3L * 60L * 60L
    /** Only nights at least this long are trimmed (naps are left alone). */
    const val MIN_NIGHT_S = 3L * 60L * 60L
    /** Fragments closer than this belong to the same night. */
    const val NIGHT_GAP_S = 2L * 60L * 60L
    const val MIN_KEEP_FRACTION = 0.75
    const val MAX_SAMPLES = 10

    /** The trim in force for detection. Set from the app's stored corrections at startup and after each
     *  edit; part of the detector's memo key so a change re-detects. */
    @Volatile
    var current: Trim = NONE

    /** Median of the recent samples per side, clamped to [0, cap]. */
    fun learned(samples: List<Sample>): Trim {
        if (samples.isEmpty()) return NONE
        val cap = if (samples.size >= FULL_CAP_SAMPLES) MAX_TRIM_S else EARLY_TRIM_S
        fun side(v: List<Long>): Long = median(v).coerceIn(0L, cap)
        return Trim(side(samples.map { it.onsetS }), side(samples.map { it.wakeS }))
    }

    internal fun median(v: List<Long>): Long {
        val s = v.sorted()
        val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2
    }

    /**
     * The correction a hand edit represents, relative to the raw detection, or null when it is not an
     * edge correction (too large). [appliedTrim] is the trim that was in force when [detStart]/[detEnd]
     * were detected, so the sample is the TOTAL correction, not just what was left after trimming.
     */
    fun sampleFor(detStart: Long, detEnd: Long, newStart: Long, newEnd: Long, appliedTrim: Trim): Sample? {
        if (detEnd - detStart < MIN_NIGHT_S) return null
        val onset = newStart - detStart
        val wake = detEnd - newEnd
        if (kotlin.math.abs(onset) > MAX_SAMPLE_S || kotlin.math.abs(wake) > MAX_SAMPLE_S) return null
        return Sample(onset + appliedTrim.onsetS, wake + appliedTrim.wakeS)
    }

    /**
     * New (start, end) bounds per session after trimming, index-aligned with [spans] (sorted by start).
     * Sessions closer than [NIGHT_GAP_S] form one night; a night spanning at least [MIN_NIGHT_S] has its
     * first onset moved later and its last wake moved earlier. A side is skipped when it would shrink its
     * fragment below 30 minutes or the night below [MIN_KEEP_FRACTION] of its span.
     */
    fun trimmedBounds(spans: List<Pair<Long, Long>>, trim: Trim): List<Pair<Long, Long>> {
        val out = spans.toMutableList()
        if (trim.isZero || spans.isEmpty()) return out
        var i = 0
        while (i < spans.size) {
            var j = i
            while (j + 1 < spans.size && spans[j + 1].first - spans[j].second <= NIGHT_GAP_S) j++
            val nightStart = spans[i].first
            val nightEnd = spans[j].second
            val span = nightEnd - nightStart
            if (span >= MIN_NIGHT_S) {
                val budget = (span * (1.0 - MIN_KEEP_FRACTION)).toLong()
                var onset = trim.onsetS.coerceAtLeast(0L)
                var wake = trim.wakeS.coerceAtLeast(0L)
                if (onset + wake > budget) {
                    val scale = budget.toDouble() / (onset + wake).toDouble()
                    onset = (onset * scale).toLong(); wake = (wake * scale).toLong()
                }
                val minFrag = 30L * 60L
                val first = out[i]
                if (onset > 0 && first.second - (first.first + onset) >= minFrag) {
                    out[i] = (first.first + onset) to first.second
                }
                val last = out[j]
                if (wake > 0 && (last.second - wake) - last.first >= minFrag) {
                    out[j] = last.first to (last.second - wake)
                }
            }
            i = j + 1
        }
        return out
    }
}
