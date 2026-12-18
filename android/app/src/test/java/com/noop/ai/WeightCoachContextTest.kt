package com.noop.ai

import com.noop.data.WeightEntry
import com.noop.data.WeightGoal
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class WeightCoachContextTest {
    private val today = LocalDate.of(2026, 12, 12)

    private fun losing(days: Int) = (0 until days).map { i ->
        WeightEntry(today.minusDays((days - 1 - i).toLong()).toString(), 90.0 - 0.1 * i)
    }

    @Test
    fun noWeighInsMeansNoBlock() {
        assertNull(WeightCoachContext.summary(emptyList(), null, today, imperial = false))
    }

    @Test
    fun blockCarriesTrendRateAndGoal() {
        val goal = WeightGoal(targetKg = 80.0, startKg = 90.0, startDay = today.minusDays(40).toString())
        val text = WeightCoachContext.summary(losing(40), goal, today, imperial = false)!!
        assertTrue(text, text.contains("weight loss"))
        assertTrue(text, text.contains("latest 86.1 kg"))
        assertTrue(text, text.contains("per week"))
        assertTrue(text, text.contains("goal: 80.0 kg"))
        assertTrue(text, text.contains("to go"))
        assertTrue(text, text.contains("streak 40"))
    }

    @Test
    fun imperialAddsPounds() {
        val text = WeightCoachContext.summary(losing(3), null, today, imperial = true)!!
        assertTrue(text, text.contains("lb)"))
    }
}
