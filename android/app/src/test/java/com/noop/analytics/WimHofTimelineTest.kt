package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WimHofTimelineTest {
    private fun s(m: Int, sec: Int) = (m * 60 + sec) * 1000

    @Test
    fun introAndCoolDownAreNotCharted() {
        assertNull(WimHofTimeline.partAt(s(0, 10)))
        assertNull(WimHofTimeline.partAt(s(10, 20)))
    }

    @Test
    fun partsFollowTheRecording() {
        assertEquals(WimHof.Part.BREATHE, WimHofTimeline.partAt(s(1, 0)))
        assertEquals(WimHof.Part.HOLD, WimHofTimeline.partAt(s(2, 0)))
        assertEquals(WimHof.Part.RECOVER, WimHofTimeline.partAt(s(2, 55)))
        assertEquals(WimHof.Part.BREATHE, WimHofTimeline.partAt(s(4, 0)))
        assertEquals(WimHof.Part.HOLD, WimHofTimeline.partAt(s(5, 30)))
        assertEquals(WimHof.Part.HOLD, WimHofTimeline.partAt(s(9, 0)))
        assertEquals(WimHof.Part.RECOVER, WimHofTimeline.partAt(s(10, 0)))
    }

    @Test
    fun holdLengthsMatchTheRecording() {
        val holds = WimHofTimeline.DEFAULT.zipWithNext()
            .filter { it.first.part == WimHof.Part.HOLD }
            .map { (it.second.atMs - it.first.atMs) / 1000 }
        assertEquals(listOf(59, 94, 94), holds)
        assertEquals(3, WimHofTimeline.rounds())
    }

    @Test
    fun fileLengthCheck() {
        assertNull(WimHofTimeline.lengthProblem(660_000L))   // the wearer's 11:00 recording
        assertNull(WimHofTimeline.lengthProblem(672_000L))   // within tolerance
        assertNull(WimHofTimeline.lengthProblem(null))       // unknown length: no warning
        assertEquals(true, WimHofTimeline.lengthProblem(300_000L)?.contains("shorter"))
        assertEquals(true, WimHofTimeline.lengthProblem(900_000L)?.contains("different recording"))
    }

    @Test
    fun holdsStartedCountsUp() {
        assertEquals(0, WimHofTimeline.holdsStarted(s(1, 0)))
        assertEquals(1, WimHofTimeline.holdsStarted(s(2, 0)))
        assertEquals(3, WimHofTimeline.holdsStarted(s(10, 0)))
    }
}
