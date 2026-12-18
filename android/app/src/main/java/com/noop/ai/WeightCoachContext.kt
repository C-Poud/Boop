package com.noop.ai

import android.content.Context
import com.noop.analytics.WeightStats
import com.noop.data.WeightEntry
import com.noop.data.WeightGoal
import com.noop.data.WeightStore
import java.time.LocalDate
import java.util.Locale

/**
 * The Coach's weight context: a short plain-text summary of the wearer's daily weigh-ins and goal, so a
 * question like "Am I on track?" gets a real answer. Sent only under the Coach's existing data consent.
 * Summary numbers only (latest, trend, changes, rate, goal), no raw list.
 */
internal object WeightCoachContext {

    fun block(ctx: Context): String? {
        val store = WeightStore.get(ctx)
        val imperial = runCatching {
            com.noop.ui.UnitPrefs.system(ctx) == com.noop.ui.UnitSystem.IMPERIAL
        }.getOrDefault(false)
        return summary(store.entries(), store.goal(), LocalDate.now(), imperial)
    }

    /** Pure: the block for [entries] (any order) and [goal] as of [today], or null without weigh-ins. */
    internal fun summary(entries: List<WeightEntry>, goal: WeightGoal?, today: LocalDate, imperial: Boolean): String? {
        if (entries.isEmpty()) return null
        val points = WeightStats.trend(entries.map { it.day to it.kg })
        val latest = points.last()
        val trend = WeightStats.trendOn(points, today) ?: latest.trendKg
        fun kg(v: Double): String {
            val k = String.format(Locale.US, "%.1f kg", v)
            return if (imperial) "$k (${String.format(Locale.US, "%.1f lb", WeightStats.kgToLb(v))})" else k
        }
        fun delta(v: Double): String {
            val k = String.format(Locale.US, "%+.1f kg", v)
            return if (imperial) "$k (${String.format(Locale.US, "%+.1f lb", WeightStats.kgToLb(v))})" else k
        }
        val week = WeightStats.change(points, today, 7)
        val month = WeightStats.change(points, today, 30)
        val rate = WeightStats.weeklyRate(points, today)
        val streak = WeightStats.streak(points.map { it.day }.toSet(), today)
        return buildString {
            append("Weight (user's own daily weigh-ins; the user is working on weight loss):\n")
            append("latest ${kg(latest.kg)} on ${latest.day}; trend weight ${kg(trend)} ")
            append("(smoothed to remove day-to-day water swings)\n")
            append("trend change: last 7 days ${week?.let { delta(it) } ?: "n/a"}, ")
            append("last 30 days ${month?.let { delta(it) } ?: "n/a"}; ")
            append("rate ${rate?.let { delta(it) + " per week" } ?: "not enough weigh-ins yet"}\n")
            append("weigh-ins: ${points.size} total, current daily streak $streak")
            if (goal != null) {
                val progress = WeightStats.goalProgress(goal.startKg, goal.targetKg, trend)
                val eta = WeightStats.projectedGoalDay(trend, goal.targetKg, rate, today)
                append("\ngoal: ${kg(goal.targetKg)} (started at ${kg(goal.startKg)} on ${goal.startDay}); ")
                append("${(progress * 100).toInt()}% of the way, ${kg(kotlin.math.abs(trend - goal.targetKg))} to go; ")
                append(
                    eta?.let { "on the current trend, reached around $it" }
                        ?: "no projected date (the trend is flat, moving away from the goal, or too new)",
                )
            }
        }
    }
}
