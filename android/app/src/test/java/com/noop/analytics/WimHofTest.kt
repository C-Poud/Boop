package com.noop.analytics

import com.noop.data.WimHofStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WimHofTest {
    @Test
    fun configIsClampedToSafeBounds() {
        val c = WimHof.Config(rounds = 20, breaths = 5, recoverySeconds = 90).clamped()
        assertEquals(WimHof.MAX_ROUNDS, c.rounds)
        assertEquals(WimHof.MIN_BREATHS, c.breaths)
        assertEquals(30, c.recoverySeconds)
    }

    @Test
    fun paceSetsHalfBreathLength() {
        assertEquals(1600L, WimHof.Config(pace = WimHof.Pace.NORMAL).halfMs)
        assertTrue(WimHof.Config(pace = WimHof.Pace.FAST).halfMs < WimHof.Config(pace = WimHof.Pace.SLOW).halfMs)
    }

    @Test
    fun sessionSummaries() {
        val s = WimHof.Session(1L, listOf(65, 90, 120), 30, WimHof.Pace.NORMAL)
        assertEquals(120, s.best)
        assertEquals(91, s.average)
        assertEquals(275, s.totalHold)
        assertEquals(150, WimHof.personalBest(listOf(s, s.copy(startedAt = 2L, retentionsSec = listOf(150)))))
        assertEquals(0, WimHof.personalBest(emptyList()))
    }

    @Test
    fun mmssFormatting() {
        assertEquals("0:05", WimHof.mmss(5))
        assertEquals("2:31", WimHof.mmss(151))
    }

    @Test
    fun sessionsRoundTripThroughStorageJson() {
        val a = WimHof.Session(1_700_000_000L, listOf(70, 95), 35, WimHof.Pace.FAST)
        val b = WimHof.Session(1_600_000_000L, listOf(60), 30, WimHof.Pace.SLOW)
        val back = WimHofStore.decode(WimHofStore.encode(listOf(a, b)))
        assertEquals(listOf(b, a), back) // sorted oldest first
    }

    @Test
    fun heartRateSummaryIgnoresMissingSeconds() {
        val s = WimHof.hrSummary(listOf(0, 80, 90, 0, 70, 60))!!
        assertEquals(75, s.avg)
        assertEquals(60, s.min)
        assertEquals(90, s.max)
        assertEquals(80, s.start)
        assertEquals(60, s.end)
        assertEquals(null, WimHof.hrSummary(listOf(0, 0)))
    }

    @Test
    fun holdDropIsStartOfHoldToLowest() {
        // seconds 0-3 breathing, 4-9 hold (starts at 95, bottoms at 70), 10-11 recovery
        val hr = listOf(100, 110, 105, 100, 95, 90, 80, 70, 75, 85, 90, 95)
        val segs = listOf(
            WimHof.Segment(0, 4, WimHof.Part.BREATHE),
            WimHof.Segment(4, 10, WimHof.Part.HOLD),
            WimHof.Segment(10, 12, WimHof.Part.RECOVER),
        )
        assertEquals(listOf<Int?>(25), WimHof.holdDrops(hr, segs))
        assertEquals(listOf<Int?>(null), WimHof.holdDrops(List(12) { 0 }, segs))
    }

    @Test
    fun heartRateAndPartsRoundTripThroughStorage() {
        val s = WimHof.Session(
            1L, listOf(60), 30, WimHof.Pace.NORMAL,
            hr = listOf(0, 80, 82, 75),
            segments = listOf(WimHof.Segment(0, 2, WimHof.Part.BREATHE), WimHof.Segment(2, 4, WimHof.Part.HOLD)),
        )
        assertEquals(listOf(s), WimHofStore.decode(WimHofStore.encode(listOf(s))))
    }

    @Test
    fun corruptStorageDecodesToNothing() {
        assertEquals(emptyList<WimHof.Session>(), WimHofStore.decode("not json"))
        assertEquals(emptyList<WimHof.Session>(), WimHofStore.decode(null))
        // A session with no usable holds is dropped.
        assertEquals(emptyList<WimHof.Session>(), WimHofStore.decode("""[{"t":1,"r":[0],"b":30,"p":"NORMAL"}]"""))
    }
}
