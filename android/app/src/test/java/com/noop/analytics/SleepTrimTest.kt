package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepTrimTest {
    private val m = 60L
    private val h = 3600L

    @Test fun learnedIsZeroWithoutSamples() {
        assertTrue(SleepTrim.learned(emptyList()).isZero)
    }

    @Test fun oneCorrectionIsCappedAtThirtyMinutes() {
        // Tonight's case: fell asleep 22 min after the detected onset, woke 28 min before the detected wake.
        val t = SleepTrim.learned(listOf(SleepTrim.Sample(22 * m, 28 * m)))
        assertEquals(22 * m, t.onsetS)
        assertEquals(28 * m, t.wakeS)
        val big = SleepTrim.learned(listOf(SleepTrim.Sample(50 * m, 45 * m)))
        assertEquals(30 * m, big.onsetS)
        assertEquals(30 * m, big.wakeS)
    }

    @Test fun medianOfThreeUsesFullCapAndIgnoresNegative() {
        val t = SleepTrim.learned(listOf(
            SleepTrim.Sample(40 * m, -10 * m), SleepTrim.Sample(45 * m, -5 * m), SleepTrim.Sample(90 * m, -20 * m),
        ))
        assertEquals(45 * m, t.onsetS)
        assertEquals(0L, t.wakeS) // never extends a night
    }

    @Test fun sampleIsRelativeToRawDetection() {
        val det = 1_000_000L
        val s = SleepTrim.sampleFor(det, det + 6 * h, det + 10 * m, det + 6 * h - 5 * m, SleepTrim.Trim(20 * m, 15 * m))!!
        assertEquals(30 * m, s.onsetS)
        assertEquals(20 * m, s.wakeS)
    }

    @Test fun napsAndHugeFixesAreNotLearned() {
        assertNull(SleepTrim.sampleFor(0, 2 * h, 10 * m, 2 * h, SleepTrim.NONE))
        assertNull(SleepTrim.sampleFor(0, 8 * h, 4 * h, 8 * h, SleepTrim.NONE))
    }

    @Test fun trimsFirstOnsetAndLastWakeOfANight() {
        val spans = listOf(0L to 3 * h, (3 * h + 20 * m) to 7 * h, (12 * h) to (12 * h + 40 * m))
        val out = SleepTrim.trimmedBounds(spans, SleepTrim.Trim(20 * m, 25 * m))
        assertEquals(20 * m to 3 * h, out[0])
        assertEquals((3 * h + 20 * m) to (7 * h - 25 * m), out[1])
        assertEquals(spans[2], out[2]) // a separate short nap is untouched
    }

    @Test fun neverCutsBelowThreeQuartersOfTheNight() {
        val out = SleepTrim.trimmedBounds(listOf(0L to 4 * h), SleepTrim.Trim(60 * m, 60 * m))
        val kept = out[0].second - out[0].first
        assertTrue(kept >= (4 * h * 0.75).toLong() - 1)
    }

    @Test fun zeroTrimIsIdentity() {
        val spans = listOf(0L to 8 * h)
        assertEquals(spans, SleepTrim.trimmedBounds(spans, SleepTrim.NONE))
    }
}
