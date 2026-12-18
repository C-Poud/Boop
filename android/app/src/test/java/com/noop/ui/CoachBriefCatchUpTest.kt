package com.noop.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class CoachBriefCatchUpTest {
    private fun at(h: Int, m: Int): Long = Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 13, h, m, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun key(ms: Long) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date(ms))

    @Test fun dueAfterBriefTimeWhenNotRunToday() {
        assertTrue(CoachBriefScheduler.isCatchUpDue(true, 7 * 60, "2026-12-12", at(9, 30)))
        assertTrue(CoachBriefScheduler.isCatchUpDue(true, 7 * 60, null, at(7, 0)))
    }

    @Test fun notDueBeforeBriefTime() {
        assertFalse(CoachBriefScheduler.isCatchUpDue(true, 7 * 60, "2026-12-12", at(6, 59)))
    }

    @Test fun notDueWhenAlreadyRanTodayOrOff() {
        val now = at(9, 0)
        assertFalse(CoachBriefScheduler.isCatchUpDue(true, 7 * 60, key(now), now))
        assertFalse(CoachBriefScheduler.isCatchUpDue(false, 7 * 60, null, now))
    }
}
