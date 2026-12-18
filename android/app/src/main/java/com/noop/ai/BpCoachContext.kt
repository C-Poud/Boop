package com.noop.ai

import android.content.Context
import com.noop.analytics.BloodPressureStats
import com.noop.data.BloodPressureStore
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * The Coach's blood-pressure context: a short plain-text summary of the WEARER's own home-cuff readings
 * (the "Me" person only, never family members), sent only under the Coach's existing data consent.
 * Summary numbers only, no raw reading list.
 */
internal object BpCoachContext {

    fun block(ctx: Context, zone: ZoneId = ZoneId.systemDefault()): String? {
        val now = System.currentTimeMillis() / 1000
        val readings = BloodPressureStore.get(ctx).readings(BloodPressureStore.SELF_ID, now - 90L * 86400)
        if (readings.isEmpty()) return null
        fun fmt(s: BloodPressureStats.Summary?) =
            s?.let { "${it.systolic.roundToInt()}/${it.diastolic.roundToInt()} mmHg (n=${it.count})" } ?: "no readings"
        val latest = readings.last()
        val week = BloodPressureStats.summarize(readings.filter { it.takenAt >= now - 7L * 86400 })
        val month = BloodPressureStats.summarize(readings.filter { it.takenAt >= now - 30L * 86400 })
        val quarter = BloodPressureStats.summarize(readings)
        val (am, pm) = BloodPressureStats.morningEvening(readings, zone)
        return buildString {
            append("Blood pressure (user's own home cuff readings, last 90 days):\n")
            append("latest ${latest.systolic}/${latest.diastolic} mmHg")
            latest.pulse?.let { append(", pulse $it bpm") }
            append(" on ${BloodPressureStats.localDate(latest.takenAt, zone)}\n")
            append("7-day avg ${fmt(week)}; 30-day avg ${fmt(month)}; 90-day avg ${fmt(quarter)}\n")
            append("morning (04-12) avg ${fmt(am)}; evening (17-24) avg ${fmt(pm)}")
        }
    }
}