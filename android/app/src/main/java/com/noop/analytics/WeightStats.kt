package com.noop.analytics

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * Pure maths for the daily weight tracker. Everything is kilograms and local "YYYY-MM-DD" days.
 *
 * Day-to-day scale weight swings by a kilo or more with water, salt and food in the gut, so a single
 * reading says little about fat loss. The TREND is an exponentially smoothed weight (each weigh-in moves
 * it [SMOOTHING] of the way toward the new reading, the classic "Hacker's Diet" average), which is what
 * the rate, goal progress and projection are computed from.
 */
object WeightStats {
    /** How far each weigh-in pulls the trend toward itself. */
    const val SMOOTHING = 0.1

    /** A weigh-in with the trend as of that day. */
    data class Point(val day: LocalDate, val kg: Double, val trendKg: Double)

    /** Weigh-ins (any order, one per day) to trend points, oldest first. The first reading seeds the trend. */
    fun trend(entries: List<Pair<String, Double>>): List<Point> {
        val sorted = entries.mapNotNull { (d, kg) -> runCatching { LocalDate.parse(d) }.getOrNull()?.let { it to kg } }
            .sortedBy { it.first }
        val out = ArrayList<Point>(sorted.size)
        var t: Double? = null
        for ((day, kg) in sorted) {
            val prev = t
            t = if (prev == null) kg else prev + SMOOTHING * (kg - prev)
            out += Point(day, kg, t)
        }
        return out
    }

    /** The trend as of [day]: the last point on or before it, or null before the first weigh-in. */
    fun trendOn(points: List<Point>, day: LocalDate): Double? = points.lastOrNull { !it.day.isAfter(day) }?.trendKg

    /** Mean of the weigh-ins in the [days] days ending [today] (inclusive), or null when there are none. */
    fun average(points: List<Point>, today: LocalDate, days: Int): Double? {
        val from = today.minusDays((days - 1).toLong())
        val xs = points.filter { !it.day.isBefore(from) && !it.day.isAfter(today) }.map { it.kg }
        return if (xs.isEmpty()) null else xs.average()
    }

    /** Trend change over the last [days] days (negative = lost), or null without a trend at both ends. */
    fun change(points: List<Point>, today: LocalDate, days: Int): Double? {
        val now = trendOn(points, today) ?: return null
        val then = trendOn(points, today.minusDays(days.toLong())) ?: return null
        return now - then
    }

    /**
     * Trend rate in kg per WEEK over the last [windowDays] days (least-squares slope of the trend), or
     * null with fewer than [MIN_POINTS_FOR_RATE] weigh-ins spanning at least a week.
     */
    fun weeklyRate(points: List<Point>, today: LocalDate, windowDays: Int = 28): Double? {
        val from = today.minusDays(windowDays.toLong())
        val w = points.filter { !it.day.isBefore(from) && !it.day.isAfter(today) }
        if (w.size < MIN_POINTS_FOR_RATE) return null
        val x0 = w.first().day
        if (ChronoUnit.DAYS.between(x0, w.last().day) < 7) return null
        val xs = w.map { ChronoUnit.DAYS.between(x0, it.day).toDouble() }
        val ys = w.map { it.trendKg }
        val mx = xs.average()
        val my = ys.average()
        var num = 0.0
        var den = 0.0
        for (i in xs.indices) {
            num += (xs[i] - mx) * (ys[i] - my)
            den += (xs[i] - mx) * (xs[i] - mx)
        }
        if (den == 0.0) return null
        return num / den * 7.0
    }

    const val MIN_POINTS_FOR_RATE = 4

    /** 0..1 of the way from [startKg] to [targetKg], measured at [currentKg]. Works for gain goals too. */
    fun goalProgress(startKg: Double, targetKg: Double, currentKg: Double): Double {
        val span = startKg - targetKg
        if (span == 0.0) return 1.0
        return ((startKg - currentKg) / span).coerceIn(0.0, 1.0)
    }

    /**
     * The day the trend reaches [targetKg] at [weeklyRateKg], or null when it is moving the wrong way,
     * too slowly to matter (under 50 g a week), already there, or more than two years out.
     */
    fun projectedGoalDay(currentKg: Double, targetKg: Double, weeklyRateKg: Double?, today: LocalDate): LocalDate? {
        val rate = weeklyRateKg ?: return null
        val remaining = targetKg - currentKg
        if (abs(remaining) < 0.05) return null
        if (abs(rate) < 0.05 || (remaining < 0) != (rate < 0)) return null
        val days = remaining / rate * 7.0
        if (days > 730) return null
        return today.plusDays(kotlin.math.ceil(days).toLong())
    }

    /**
     * Consecutive days with a weigh-in, ending today, or ending yesterday when today is not logged yet
     * (so the streak doesn't read 0 every morning before the scale).
     */
    fun streak(days: Set<LocalDate>, today: LocalDate): Int {
        var d = if (today in days) today else today.minusDays(1)
        var n = 0
        while (d in days) {
            n++
            d = d.minusDays(1)
        }
        return n
    }

    const val KG_PER_LB = 0.45359237
    fun kgToLb(kg: Double): Double = kg / KG_PER_LB
    fun lbToKg(lb: Double): Double = lb * KG_PER_LB
}
