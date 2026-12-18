package com.noop.analytics

import com.noop.ai.BpPhotoReader
import com.noop.data.BpReading
import com.noop.data.BpValidation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class BloodPressureStatsTest {
    private val zone: ZoneId = ZoneOffset.UTC
    private fun at(day: String, h: Int, m: Int = 0) =
        LocalDate.parse(day).atTime(h, m).atZone(zone).toEpochSecond()
    private fun r(day: String, h: Int, sys: Int, dia: Int, pulse: Int? = null) =
        BpReading(personId = "self", takenAt = at(day, h), systolic = sys, diastolic = dia, pulse = pulse)

    @Test fun summarizeAveragesAndSkipsMissingPulse() {
        val s = BloodPressureStats.summarize(listOf(r("2026-11-01", 8, 130, 80, 60), r("2026-11-01", 20, 120, 70)))!!
        assertEquals(2, s.count)
        assertEquals(125.0, s.systolic, 1e-9)
        assertEquals(75.0, s.diastolic, 1e-9)
        assertEquals(60.0, s.pulse!!, 1e-9)
        assertNull(BloodPressureStats.summarize(emptyList()))
    }

    @Test fun rollingMeanWeighsEachReadingOverSevenDays() {
        val rs = listOf(
            r("2026-11-01", 8, 140, 90),
            r("2026-11-05", 8, 120, 80), r("2026-11-05", 20, 130, 80),
            r("2026-11-09", 8, 110, 70), // 11-01 has left the 7-day window by now
        )
        val roll = BloodPressureStats.rollingMeans(rs, zone)
        assertEquals(listOf("2026-11-01", "2026-11-05", "2026-11-09"), roll.map { it.date.toString() })
        assertEquals(130.0, roll[1].systolic, 1e-9) // (140 + 120 + 130) / 3
        assertEquals(120.0, roll[2].systolic, 1e-9) // (120 + 130 + 110) / 3
    }

    @Test fun morningEveningAndHourBlocks() {
        val rs = listOf(r("2026-11-01", 7, 135, 85), r("2026-11-01", 19, 125, 78), r("2026-11-01", 14, 150, 95))
        val (am, pm) = BloodPressureStats.morningEvening(rs, zone)
        assertEquals(135.0, am!!.systolic, 1e-9)
        assertEquals(125.0, pm!!.systolic, 1e-9)
        val blocks = BloodPressureStats.hourBlocks(rs, zone)
        assertEquals(6, blocks.size)
        assertEquals(135.0, blocks[1]!!, 1e-9)
        assertEquals(150.0, blocks[3]!!, 1e-9)
        assertEquals(125.0, blocks[4]!!, 1e-9)
        assertNull(blocks[0])
    }

    @Test fun guidelineCategoriesFollowAccAha2017() {
        assertEquals(BloodPressureStats.Category.NORMAL, BloodPressureStats.category(118.0, 76.0))
        assertEquals(BloodPressureStats.Category.ELEVATED, BloodPressureStats.category(124.0, 78.0))
        assertEquals(BloodPressureStats.Category.STAGE_1, BloodPressureStats.category(133.0, 74.0))
        assertEquals(BloodPressureStats.Category.STAGE_1, BloodPressureStats.category(118.0, 84.0))
        assertEquals(BloodPressureStats.Category.STAGE_2, BloodPressureStats.category(142.0, 70.0))
        assertEquals(BloodPressureStats.Category.SEVERE, BloodPressureStats.category(185.0, 100.0))
    }

    @Test fun pearsonNeedsEnoughPairsAndVariance() {
        assertNull(BloodPressureStats.pearson(listOf(1.0, 2.0), listOf(1.0, 2.0)))
        val xs = (1..10).map { it.toDouble() }
        assertEquals(1.0, BloodPressureStats.pearson(xs, xs.map { 2 * it + 3 })!!, 1e-9)
        assertEquals(-1.0, BloodPressureStats.pearson(xs, xs.map { -it })!!, 1e-9)
        assertNull(BloodPressureStats.pearson(xs, xs.map { 5.0 }))
    }

    @Test fun validationRejectsImplausiblePairs() {
        assertNull(BpValidation.problem(133, 74, 68))
        assertNotNull(BpValidation.problem(74, 133, 68))
        assertNotNull(BpValidation.problem(300, 74, null))
        assertNotNull(BpValidation.problem(133, 74, 10))
        assertNotNull(BpValidation.problem(null, 74, null))
    }

    @Test fun photoReplyParsesJsonEvenWithSurroundingText() {
        val res = BpPhotoReader.parseReply("Here you go:\n```json\n{\"systolic\": 133, \"diastolic\": 74, \"pulse\": 68, \"time\": \"14:04\"}\n```")
        assertEquals(133, res.systolic)
        assertEquals(74, res.diastolic)
        assertEquals(68, res.pulse)
        assertEquals("14:04", res.time)
        val noTime = BpPhotoReader.parseReply("{\"systolic\":\"121\",\"diastolic\":79,\"pulse\":null,\"time\":\"2:04 PM\"}")
        assertEquals(121, noTime.systolic)
        assertNull(noTime.pulse)
        assertNull(noTime.time)
    }

    @Test fun photoReplyRejectsUnreadableOrImplausible() {
        for (bad in listOf("{\"error\":\"unreadable\"}", "no json here", "{\"systolic\":74,\"diastolic\":133}")) {
            try {
                BpPhotoReader.parseReply(bad)
                fail("expected a rejection for $bad")
            } catch (e: Exception) {
                assertTrue(e.message!!.isNotBlank())
            }
        }
    }
}