package com.noop.analytics

/**
 * Where each part of a guided recording falls, so a My audio session runs hands-free: Boop follows the
 * audio's position instead of taps. [DEFAULT] matches the wearer's three-round recording (intro until
 * 0:18, cool-down from 10:07, neither charted).
 */
object WimHofTimeline {
    /** From [atMs] into the recording, the session is in [part] (null = intro / cool-down, not charted). */
    data class Mark(val atMs: Int, val part: WimHof.Part?)

    val DEFAULT: List<Mark> = listOf(
        Mark(0, null),
        Mark(18_000, WimHof.Part.BREATHE),
        Mark(110_000, WimHof.Part.HOLD),
        Mark(169_000, WimHof.Part.RECOVER),
        Mark(189_000, WimHof.Part.BREATHE),
        Mark(289_000, WimHof.Part.HOLD),
        Mark(383_000, WimHof.Part.RECOVER),
        Mark(397_000, WimHof.Part.BREATHE),
        Mark(498_000, WimHof.Part.HOLD),
        Mark(592_000, WimHof.Part.RECOVER),
        Mark(607_000, null),
    )

    /** The part at [posMs] into the recording. */
    fun partAt(posMs: Int, marks: List<Mark> = DEFAULT): WimHof.Part? =
        marks.lastOrNull { it.atMs <= posMs }?.part

    /** How many holds have started by [posMs] (the current round number while breathing is this + 1). */
    fun holdsStarted(posMs: Int, marks: List<Mark> = DEFAULT): Int =
        marks.count { it.part == WimHof.Part.HOLD && it.atMs <= posMs }

    /** Total holds in the recording. */
    fun rounds(marks: List<Mark> = DEFAULT): Int = marks.count { it.part == WimHof.Part.HOLD }

    /** Length of the recording [DEFAULT] was made from (11:00, outro included). */
    const val EXPECTED_LENGTH_MS = 660_000

    /** How far a file's length may differ from [EXPECTED_LENGTH_MS] and still be the same recording. */
    const val LENGTH_TOLERANCE_MS = 20_000

    /**
     * Why a file of [durMs] probably isn't the recording the timeline follows, or null when it fits (or
     * its length is unknown). A file shorter than the last mark can't reach the last hold at all.
     */
    fun lengthProblem(durMs: Long?, marks: List<Mark> = DEFAULT): String? {
        if (durMs == null || durMs <= 0) return null
        val len = WimHof.mmss((durMs / 1000).toInt())
        val expected = WimHof.mmss(EXPECTED_LENGTH_MS / 1000)
        return when {
            durMs < (marks.lastOrNull()?.atMs ?: 0) ->
                "This file is $len long, shorter than the timeline (about $expected), so its holds would be marked at the wrong times."
            kotlin.math.abs(durMs - EXPECTED_LENGTH_MS) > LENGTH_TOLERANCE_MS ->
                "This file is $len long; the timeline expects about $expected. If it's a different recording, its holds will be marked at the wrong times."
            else -> null
        }
    }
}
