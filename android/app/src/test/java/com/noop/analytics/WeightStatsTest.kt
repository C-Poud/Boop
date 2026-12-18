package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class WeightStatsTest {
    private val today = LocalDate.of(2026, 12, 12)

    private fun daily(start: Double, perDay: Double, days: Int): List<Pair<String, Double>> =
        (0 until days).map { i -> today.minusDays((days - 1 - i).toLong()).toString() to start + perDay * i }

    @Test
    fun trendSeedsWithFirstReadingAndMovesTenPercent() {
        val pts = WeightStats.trend(listOf("2026-12-01" to 80.0, "2026-12-02" to 79.0))
        assertEquals(80.0, pts[0].trendKg, 1e-9)
        assertEquals(79.9, pts[1].trendKg, 1e-9)
    }

    @Test
    fun trendSortsInputAndSkipsBadDays() {
        val pts = WeightStats.trend(listOf("2026-12-02" to 79.0, "nope" to 1.0, "2026-12-01" to 80.0))
        assertEquals(listOf(LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-02")), pts.map { it.day })
    }

    @Test
    fun steadyLossGivesNegativeWeeklyRate() {
        // 0.1 kg a day down for 28 days → the trend lags but its slope approaches −0.7 kg/week.
        val pts = WeightStats.trend(daily(90.0, -0.1, 60))
        val rate = WeightStats.weeklyRate(pts, today)!!
        assertTrue("rate $rate", rate < -0.55 && rate > -0.75)
    }

    @Test
    fun rateNeedsAWeekOfWeighIns() {
        val pts = WeightStats.trend(daily(90.0, -0.1, 5))
        assertNull(WeightStats.weeklyRate(pts, today))
    }

    @Test
    fun averageAndChange() {
        val pts = WeightStats.trend(daily(80.0, 0.0, 10))
        assertEquals(80.0, WeightStats.average(pts, today, 7)!!, 1e-9)
        assertEquals(0.0, WeightStats.change(pts, today, 7)!!, 1e-9)
        assertNull(WeightStats.change(pts, today, 30)) // no trend 30 days back
    }

    @Test
    fun goalProgressForLossAndGain() {
        assertEquals(0.5, WeightStats.goalProgress(90.0, 80.0, 85.0), 1e-9)
        assertEquals(0.0, WeightStats.goalProgress(90.0, 80.0, 92.0), 1e-9)
        assertEquals(1.0, WeightStats.goalProgress(90.0, 80.0, 79.0), 1e-9)
        assertEquals(0.25, WeightStats.goalProgress(60.0, 64.0, 61.0), 1e-9)
    }

    @Test
    fun projectionOnlyWhenMovingTowardGoal() {
        assertEquals(today.plusDays(70), WeightStats.projectedGoalDay(85.0, 80.0, -0.5, today))
        assertNull(WeightStats.projectedGoalDay(85.0, 80.0, 0.3, today))   // gaining while trying to lose
        assertNull(WeightStats.projectedGoalDay(85.0, 80.0, -0.01, today)) // effectively flat
        assertNull(WeightStats.projectedGoalDay(85.0, 80.0, null, today))
        assertNull(WeightStats.projectedGoalDay(150.0, 80.0, -0.1, today)) // over two years out
    }

    @Test
    fun streakCountsBackFromTodayOrYesterday() {
        val days = (0..4).map { today.minusDays(it.toLong()) }.toSet()
        assertEquals(5, WeightStats.streak(days, today))
        assertEquals(4, WeightStats.streak(days - today, today)) // not weighed yet today
        assertEquals(0, WeightStats.streak(setOf(today.minusDays(3)), today))
    }

    @Test
    fun poundConversionRoundTrips() {
        assertEquals(176.37, WeightStats.kgToLb(80.0), 0.01)
        assertEquals(80.0, WeightStats.lbToKg(WeightStats.kgToLb(80.0)), 1e-9)
    }
}
