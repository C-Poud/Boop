package com.noop.analytics

/**
 * What the Guided coach says, round by round, and how long each guided hold lasts.
 *
 * Shaped like a classic three-round guided session: about thirty deep, circular breaths, then a breath
 * hold of 1:00 in round one and 1:30 after that, then a 15-second recovery breath. The coach counts down
 * the last five breaths, checks in during the hold, and offers to hold past the target. The wording is
 * Boop's own.
 */
object WimHofScript {
    /** A line to speak: [at] is a breath number while breathing, or seconds into the hold while holding. */
    data class Cue(val at: Int, val text: String)

    data class Round(
        /** Spoken as the round's breathing begins. */
        val intro: String,
        /** Spoken at a breath number (1-based), before the final countdown. */
        val breathCues: List<Cue>,
        /** Seconds the guided hold lasts before the coach moves to the recovery breath. */
        val holdTargetSec: Int,
        /** Spoken at a number of seconds into the hold. */
        val holdCues: List<Cue>,
    )

    /** The last [COUNTDOWN] breaths are counted down aloud. */
    const val COUNTDOWN = 5

    const val LET_GO = "And let it all go. Breathe out, and hold."
    const val RECOVERY = "Breathe in fully, all the way, and hold it for fifteen seconds."
    const val RELEASE = "And let go."
    const val RELEASE_LAST = "And let go. Let your breathing return to its own rhythm."
    const val EXTEND = "If you'd like to stay in the hold longer, tap Keep holding."

    /** The script for round [round] (1-based) of a session with [breaths] breaths per round. */
    fun round(round: Int, breaths: Int): Round {
        val circular = (breaths * 0.35).toInt().coerceAtLeast(2)
        val focus = (breaths * 0.6).toInt().coerceAtLeast(circular + 1)
        // Keep spoken cues clear of the counted-down breaths at the end.
        fun cues(vararg c: Cue) = c.filter { it.at in 1..(breaths - COUNTDOWN) }
        return when (round) {
            1 -> Round(
                intro = "Round one. Breathe deep into the belly, then the chest, and let it go. Like a wave.",
                breathCues = cues(Cue(circular, "Keep it circular. No pause between breathing in and breathing out.")),
                holdTargetSec = 60,
                holdCues = listOf(
                    Cue(24, "Notice your heartbeat. Let it slow down. Let the relaxation spread through your fingers, your toes, your neck and your head."),
                    Cue(47, EXTEND),
                ),
            )
            2 -> Round(
                intro = "Round two. Deep into the belly and chest, and let it go.",
                breathCues = cues(
                    Cue(circular, "Circular breathing. In, and let go, without a pause."),
                    Cue(focus, "Breathe in calm. Let go of stress."),
                ),
                holdTargetSec = 90,
                holdCues = listOf(
                    Cue(23, "Tingling in your hands or feet, or feeling warm or cold, is completely normal."),
                    Cue(64, "If you need to breathe before the cue, that's fine. Just breathe in and hold."),
                    Cue(83, EXTEND),
                ),
            )
            else -> Round(
                intro = if (round == 3) "Round three, the last round. Breathe in relaxation, and let go of stress."
                else "Round $round. Breathe in relaxation, and let go of stress.",
                breathCues = cues(Cue(circular, "Keep the breath circular. No pause between in and out.")),
                holdTargetSec = 90,
                holdCues = listOf(
                    Cue(20, "Focus inward. Feel your heartbeat, and the blood flowing through your body."),
                    Cue(60, "Thirty seconds left."),
                    Cue(83, EXTEND),
                ),
            )
        }
    }

    /** The countdown word for breath [breath] of [breaths], or null outside the last [COUNTDOWN]. */
    fun countdownWord(breath: Int, breaths: Int): String? {
        val left = breaths - breath + 1
        if (left !in 1..COUNTDOWN) return null
        return when (left) {
            5 -> "Five more."
            4 -> "Four."
            3 -> "Three."
            2 -> "Two."
            else -> "Last one. Fully in."
        }
    }
}
