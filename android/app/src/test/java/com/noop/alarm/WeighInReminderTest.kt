package com.noop.alarm

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class WeighInReminderTest {
    private fun at(h: Int, m: Int) = Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 12, h, m, 0); set(Calendar.MILLISECOND, 0)
    }

    @Test
    fun laterTodayWhenStillAhead() {
        val next = WeighInReminder.nextOccurrence(7 * 60 + 30, at(6, 0))
        assertEquals(12, next.get(Calendar.DAY_OF_MONTH))
        assertEquals(7, next.get(Calendar.HOUR_OF_DAY))
        assertEquals(30, next.get(Calendar.MINUTE))
    }

    @Test
    fun tomorrowOncePassed() {
        val next = WeighInReminder.nextOccurrence(7 * 60 + 30, at(9, 0))
        assertEquals(13, next.get(Calendar.DAY_OF_MONTH))
    }
}
