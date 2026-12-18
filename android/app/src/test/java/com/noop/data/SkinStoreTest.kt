package com.noop.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SkinStoreTest {
    @Test fun checkInsRoundTrip() {
        val e = SkinStore.Entry("2026-12-15", rating = 4, tags = listOf("Dry", "Redness"), am = true, pm = false, note = "New serum")
        val back = SkinStore.decode(SkinStore.encode(listOf(e)))
        assertEquals(e, back["2026-12-15"])
        assertTrue(SkinStore.decode("junk").isEmpty())
    }

    @Test fun streakCountsBackFromTodayOrYesterday() {
        val today = LocalDate.of(2026, 12, 15)
        assertEquals(3, SkinStore.streak(setOf("2026-12-13", "2026-12-14", "2026-12-15"), today))
        assertEquals(2, SkinStore.streak(setOf("2026-12-13", "2026-12-14"), today)) // today not taken yet
        assertEquals(0, SkinStore.streak(setOf("2026-12-10"), today))
    }

    @Test fun sleepLinkNeedsEnoughDaysEachSide() {
        val ratings = mapOf("a" to 4, "b" to 5, "c" to 4, "d" to 2, "e" to 3, "f" to 2)
        val sleep = mapOf("a" to 480.0, "b" to 450.0, "c" to 430.0, "d" to 360.0, "e" to 300.0, "f" to 390.0)
        val link = SkinStore.sleepLink(ratings, sleep)!!
        assertEquals(13.0 / 3, link.longMean, 1e-9)
        assertEquals(7.0 / 3, link.shortMean, 1e-9)
        assertNull(SkinStore.sleepLink(mapOf("a" to 4), sleep))
    }

    @Test fun onlyDatedJpegsCountAsSelfies() {
        assertTrue(SkinStore.isPhotoName("2026-12-15.jpg"))
        assertFalse(SkinStore.isPhotoName("../evil.jpg"))
        assertFalse(SkinStore.isPhotoName("2026-12-15.png"))
    }
}
