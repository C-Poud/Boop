package com.noop.analytics

import java.util.Locale

/**
 * Pure rules for a guided Wim Hof breathing session.
 *
 * One round is: [Config.breaths] deep "power" breaths at the chosen [Pace], then a breath hold on an
 * empty-ish chest (the RETENTION, held as long as is comfortable and ended by the user), then a full
 * breath in held for [Config.recoverySeconds] (the RECOVERY breath). Sessions are [Config.rounds] rounds.
 */
object WimHof {
    /** Seconds for each half of a power breath (in, then out). */
    enum class Pace(val label: String, val halfSeconds: Double) {
        SLOW("Slow", 2.2),
        NORMAL("Normal", 1.6),
        FAST("Fast", 1.15),
    }

    data class Config(
        val rounds: Int = 3,
        val breaths: Int = 30,
        val pace: Pace = Pace.NORMAL,
        val recoverySeconds: Int = 15,
    ) {
        fun clamped(): Config = copy(
            rounds = rounds.coerceIn(MIN_ROUNDS, MAX_ROUNDS),
            breaths = breaths.coerceIn(MIN_BREATHS, MAX_BREATHS),
            recoverySeconds = recoverySeconds.coerceIn(10, 30),
        )

        /** Milliseconds for one half breath. */
        val halfMs: Long get() = (pace.halfSeconds * 1000).toLong()
    }

    const val MIN_ROUNDS = 1
    const val MAX_ROUNDS = 6
    const val MIN_BREATHS = 20
    const val MAX_BREATHS = 50
    val BREATH_CHOICES = listOf(30, 35, 40)

    /** Seconds of "get ready" before the first round. */
    const val GET_READY_SECONDS = 5

    /** The parts of a round, for shading the heart-rate chart. */
    enum class Part { BREATHE, HOLD, RECOVER }

    /** One part of the session, in seconds from the start of the recording. */
    data class Segment(val startSec: Int, val endSec: Int, val part: Part)

    /**
     * A finished (or stopped) session. [retentionsSec] holds one hold time per COMPLETED round. [hr] is the
     * heart rate once a second from the start (0 = no reading that second; empty without a strap), and
     * [segments] says which part of the round each stretch was.
     */
    data class Session(
        val startedAt: Long,
        val retentionsSec: List<Int>,
        val breaths: Int,
        val pace: Pace,
        val hr: List<Int> = emptyList(),
        val segments: List<Segment> = emptyList(),
    ) {
        val best: Int get() = retentionsSec.maxOrNull() ?: 0
        val average: Int get() = if (retentionsSec.isEmpty()) 0 else retentionsSec.average().toInt()
        val totalHold: Int get() = retentionsSec.sum()
    }

    /** Heart-rate summary of a session's trace. */
    data class HrSummary(val avg: Int, val min: Int, val max: Int, val start: Int, val end: Int)

    /** Average / lowest / highest / first / last valid reading, or null when the trace holds none. */
    fun hrSummary(hr: List<Int>): HrSummary? {
        val v = hr.filter { it in 30..230 }
        if (v.isEmpty()) return null
        return HrSummary(v.average().toInt(), v.min(), v.max(), v.first(), v.last())
    }

    /**
     * For each HOLD segment, how far heart rate fell from the start of the hold (the first reading in its
     * first 5 s) to its lowest point during the hold, in bpm (positive = fell). Null when the hold has no
     * readings.
     */
    fun holdDrops(hr: List<Int>, segments: List<Segment>): List<Int?> =
        segments.filter { it.part == Part.HOLD }.map { s ->
            val window = (s.startSec until minOf(s.endSec, hr.size)).map { hr[it] }.filter { it in 30..230 }
            val first = (s.startSec until minOf(s.startSec + 5, s.endSec, hr.size)).map { hr[it] }.firstOrNull { it in 30..230 }
            if (window.isEmpty() || first == null) null else first - window.min()
        }

    /** True when [hr] carries at least one real reading. */
    fun hasHr(hr: List<Int>): Boolean = hr.any { it in 30..230 }

    /** The longest hold across [sessions], or 0. */
    fun personalBest(sessions: List<Session>): Int = sessions.maxOfOrNull { it.best } ?: 0

    /** "1:05" for 65 seconds. */
    fun mmss(seconds: Int): String = String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60)

    /** Retentions shorter than this are taps by mistake and are not saved as a round. */
    const val MIN_RETENTION_SEC = 5
}
