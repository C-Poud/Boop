package com.noop.analytics

import com.noop.data.BpReading
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.sqrt

/**
 * Pure statistics for the Blood Pressure tracker. Database-free and clock-free (the zone is passed in),
 * so every function is unit-testable without a device.
 */
object BloodPressureStats {

    /** Averages over a set of readings. Pulse averages only the readings that carry one. */
    data class Summary(val count: Int, val systolic: Double, val diastolic: Double, val pulse: Double?)

    /** One calendar day's mean reading. */
    data class DayMean(val date: LocalDate, val systolic: Double, val diastolic: Double, val pulse: Double?, val count: Int)

    fun summarize(readings: List<BpReading>): Summary? {
        if (readings.isEmpty()) return null
        val pulses = readings.mapNotNull { it.pulse }
        return Summary(
            count = readings.size,
            systolic = readings.sumOf { it.systolic }.toDouble() / readings.size,
            diastolic = readings.sumOf { it.diastolic }.toDouble() / readings.size,
            pulse = if (pulses.isEmpty()) null else pulses.sum().toDouble() / pulses.size,
        )
    }

    fun localDate(ts: Long, zone: ZoneId): LocalDate = Instant.ofEpochSecond(ts).atZone(zone).toLocalDate()

    fun localHour(ts: Long, zone: ZoneId): Int = Instant.ofEpochSecond(ts).atZone(zone).hour

    /** Per-day means, oldest first. Days with no reading are absent (not zero). */
    fun dailyMeans(readings: List<BpReading>, zone: ZoneId): List<DayMean> =
        readings.groupBy { localDate(it.takenAt, zone) }
            .toSortedMap()
            .map { (date, rs) ->
                val s = summarize(rs)!!
                DayMean(date, s.systolic, s.diastolic, s.pulse, rs.size)
            }

    /**
     * Trailing [windowDays]-day mean ending on each day that has readings: every READING in
     * (day - windowDays, day] counts once, so a day with three readings weighs three times a day with one,
     * matching how a clinician averages a home log.
     */
    fun rollingMeans(readings: List<BpReading>, zone: ZoneId, windowDays: Long = 7): List<DayMean> {
        val byDay = readings.groupBy { localDate(it.takenAt, zone) }.toSortedMap()
        return byDay.keys.map { day ->
            val from = day.minusDays(windowDays - 1)
            val inWindow = byDay.filterKeys { !it.isBefore(from) && !it.isAfter(day) }.values.flatten()
            val s = summarize(inWindow)!!
            DayMean(day, s.systolic, s.diastolic, s.pulse, inWindow.size)
        }
    }

    /** Morning = 04:00-11:59, evening = 17:00-23:59 local time. Readings outside both are in neither. */
    fun morningEvening(readings: List<BpReading>, zone: ZoneId): Pair<Summary?, Summary?> {
        val morning = readings.filter { localHour(it.takenAt, zone) in 4..11 }
        val evening = readings.filter { localHour(it.takenAt, zone) in 17..23 }
        return summarize(morning) to summarize(evening)
    }

    /** Mean systolic in six 4-hour blocks starting at midnight (00-03, 04-07, ... 20-23); null = no readings. */
    fun hourBlocks(readings: List<BpReading>, zone: ZoneId): List<Double?> =
        (0 until 6).map { block ->
            val inBlock = readings.filter { localHour(it.takenAt, zone) / 4 == block }
            if (inBlock.isEmpty()) null else inBlock.sumOf { it.systolic }.toDouble() / inBlock.size
        }

    /**
     * Guideline categories from the 2017 ACC/AHA adult classification. Shown ONLY when the user turns
     * them on, and always labelled as guideline bands rather than a diagnosis.
     */
    enum class Category(val label: String) {
        NORMAL("Normal"),
        ELEVATED("Elevated"),
        STAGE_1("Stage 1"),
        STAGE_2("Stage 2"),
        SEVERE("Very high"),
    }

    fun category(systolic: Double, diastolic: Double): Category = when {
        systolic > 180 || diastolic > 120 -> Category.SEVERE
        systolic >= 140 || diastolic >= 90 -> Category.STAGE_2
        systolic >= 130 || diastolic >= 80 -> Category.STAGE_1
        systolic >= 120 -> Category.ELEVATED
        else -> Category.NORMAL
    }

    /**
     * Pearson correlation between two equal-length series. Null when fewer than [minPairs] pairs or when
     * either side has no variance. A correlation is a pattern, not a cause; callers word it that way.
     */
    fun pearson(xs: List<Double>, ys: List<Double>, minPairs: Int = 8): Double? {
        if (xs.size != ys.size || xs.size < minPairs) return null
        val n = xs.size
        val mx = xs.sum() / n
        val my = ys.sum() / n
        var sxy = 0.0; var sxx = 0.0; var syy = 0.0
        for (i in 0 until n) {
            val dx = xs[i] - mx; val dy = ys[i] - my
            sxy += dx * dy; sxx += dx * dx; syy += dy * dy
        }
        if (sxx <= 0.0 || syy <= 0.0) return null
        return sxy / sqrt(sxx * syy)
    }

    /** A plain-language strength for |r|. */
    fun strength(r: Double): String {
        val a = kotlin.math.abs(r)
        return when {
            a >= 0.6 -> "strong"
            a >= 0.4 -> "moderate"
            a >= 0.2 -> "weak"
            else -> "no clear"
        }
    }
}