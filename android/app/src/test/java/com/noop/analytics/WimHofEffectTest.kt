package com.noop.analytics

import com.noop.ai.WimHofCoachContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class WimHofEffectTest {
    private val today = LocalDate.of(2026, 12, 12)

    /** 20 mornings; the day after each session scores 70 / 60 ms, other mornings 60 / 50 ms. */
    private fun setup(): Pair<Set<LocalDate>, List<WimHofEffect.Morning>> {
        val sessionDays = (1..5).map { today.minusDays(it * 3L) }.toSet()
        val mornings = (0 until 20).map { i ->
            val d = today.minusDays(i.toLong())
            val after = d.minusDays(1) in sessionDays
            WimHofEffect.Morning(d, if (after) 70.0 else 60.0, if (after) 60.0 else 50.0)
        }
        return sessionDays to mornings
    }

    @Test
    fun comparesNextMorningAfterBreathingDays() {
        val (sessions, mornings) = setup()
        val r = WimHofEffect.compare(sessions, mornings, today)!!
        assertEquals(5, r.afterDays)
        assertEquals(15, r.otherDays)
        assertEquals(10.0, r.chargeDiff!!, 1e-9)
        assertEquals(10.0, r.hrvDiff!!, 1e-9)
    }

    @Test
    fun needsEnoughMorningsOnBothSides() {
        val (_, mornings) = setup()
        assertNull(WimHofEffect.compare(setOf(today.minusDays(3)), mornings, today))
        assertNull(WimHofEffect.compare(emptySet(), mornings, today))
    }

    @Test
    fun coachBlockSummarisesPracticeAndEffect() {
        val (sessionDays, mornings) = setup()
        val sessions = sessionDays.sorted().mapIndexed { i, d ->
            WimHof.Session(d.atTime(7, 0).toEpochSecond(ZoneOffset.UTC), listOf(60 + i * 10, 90 + i * 10), 30, WimHof.Pace.NORMAL)
        }
        val text = WimHofCoachContext.summary(sessions, mornings, today, ZoneOffset.UTC)!!
        assertTrue(text, text.contains("5 sessions in the last 30 days"))
        assertTrue(text, text.contains("personal best hold 2:10"))
        assertTrue(text, text.contains("next-morning Charge after breathing days 70 vs 60"))
        assertTrue(text, text.contains("not proof"))
        assertNull(WimHofCoachContext.summary(emptyList(), mornings, today, ZoneOffset.UTC))
    }
}
