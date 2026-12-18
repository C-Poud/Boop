package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TodaySleepSectionTest {
    @Test
    fun sleepIsItsOwnSectionInEveryDefaultOrder() {
        assertTrue(TodaySection.SLEEP in TodaySection.defaultOrder)
        val v = TodayLayoutPrefs.redesignOrder
        assertEquals(v.indexOf(TodaySection.RECOVERY_VITALS) + 1, v.indexOf(TodaySection.SLEEP))
        assertEquals(TodaySection.SLEEP, TodaySection.fromRaw("sleep"))
    }

    @Test
    fun anOldSavedLayoutGetsSleepRightAfterVitals() {
        val old = listOf(TodaySection.HERO, TodaySection.RECOVERY_VITALS, TodaySection.HEART_RATE, TodaySection.JOURNAL)
        assertEquals(
            listOf(TodaySection.HERO, TodaySection.RECOVERY_VITALS, TodaySection.SLEEP, TodaySection.HEART_RATE, TodaySection.JOURNAL),
            TodayLayoutPrefs.withSleepAfterVitals(old + TodaySection.SLEEP),
        )
    }
}
