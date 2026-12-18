package com.noop.analytics

import java.time.LocalDate

/**
 * Does Wim Hof breathing show up in the wearer's recovery? Compares the NEXT morning's Charge and HRV
 * after a day with a session against every other morning in the same window. Descriptive only: a small,
 * self-selected sample, so it is shown as "after breathing days vs other days", never as cause.
 */
object WimHofEffect {
    /** One morning's recovery numbers (the day the score belongs to). */
    data class Morning(val day: LocalDate, val charge: Double?, val hrv: Double?)

    data class Result(
        val afterDays: Int,
        val otherDays: Int,
        val chargeAfter: Double?,
        val chargeOther: Double?,
        val hrvAfter: Double?,
        val hrvOther: Double?,
    ) {
        val chargeDiff: Double? get() = if (chargeAfter != null && chargeOther != null) chargeAfter - chargeOther else null
        val hrvDiff: Double? get() = if (hrvAfter != null && hrvOther != null) hrvAfter - hrvOther else null
    }

    /** Fewest mornings on EACH side before a comparison is shown. */
    const val MIN_DAYS = 3

    /**
     * Compare mornings in the [windowDays] up to [today] (inclusive): a morning counts as "after" when
     * the day before it had a session in [sessionDays]. Null until both sides have [MIN_DAYS] mornings
     * with a Charge.
     */
    fun compare(
        sessionDays: Set<LocalDate>,
        mornings: List<Morning>,
        today: LocalDate,
        windowDays: Int = 60,
    ): Result? {
        val from = today.minusDays(windowDays.toLong())
        val inWindow = mornings.filter { !it.day.isBefore(from) && !it.day.isAfter(today) && it.charge != null }
        val (after, other) = inWindow.partition { it.day.minusDays(1) in sessionDays }
        if (after.size < MIN_DAYS || other.size < MIN_DAYS) return null
        fun avg(xs: List<Double?>): Double? = xs.filterNotNull().takeIf { it.isNotEmpty() }?.average()
        return Result(
            afterDays = after.size,
            otherDays = other.size,
            chargeAfter = avg(after.map { it.charge }),
            chargeOther = avg(other.map { it.charge }),
            hrvAfter = avg(after.map { it.hrv }),
            hrvOther = avg(other.map { it.hrv }),
        )
    }
}
