package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WimHofScriptTest {
    @Test
    fun holdTargetsAreOneMinuteThenNinetySeconds() {
        assertEquals(60, WimHofScript.round(1, 30).holdTargetSec)
        assertEquals(90, WimHofScript.round(2, 30).holdTargetSec)
        assertEquals(90, WimHofScript.round(3, 30).holdTargetSec)
        assertEquals(90, WimHofScript.round(5, 30).holdTargetSec)
    }

    @Test
    fun lastFiveBreathsAreCountedDown() {
        assertNull(WimHofScript.countdownWord(25, 30))
        assertEquals("Five more.", WimHofScript.countdownWord(26, 30))
        assertEquals("Two.", WimHofScript.countdownWord(29, 30))
        assertEquals("Last one. Fully in.", WimHofScript.countdownWord(30, 30))
    }

    @Test
    fun breathCuesNeverClashWithTheCountdown() {
        for (breaths in listOf(20, 30, 35, 40, 50)) for (r in 1..4) {
            val cues = WimHofScript.round(r, breaths).breathCues
            assertTrue(cues.all { it.at in 1..(breaths - WimHofScript.COUNTDOWN) })
        }
    }

    @Test
    fun holdCuesFallInsideTheTargetAndOfferToExtend() {
        for (r in 1..3) {
            val round = WimHofScript.round(r, 30)
            assertTrue(round.holdCues.all { it.at < round.holdTargetSec })
            assertEquals(WimHofScript.EXTEND, round.holdCues.last().text)
        }
        assertEquals("Thirty seconds left.", WimHofScript.round(3, 30).holdCues.first { it.at == 60 }.text)
    }
}
