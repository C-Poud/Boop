package com.noop.ai

import android.content.Context
import com.noop.analytics.WimHof
import com.noop.analytics.WimHofEffect
import com.noop.data.DailyMetric
import com.noop.data.WimHofStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * The Coach's Wim Hof context: how often the wearer has been practising, their hold times and how they
 * are trending, how far heart rate dropped during holds, and next-morning Charge/HRV after breathing days
 * vs other days. Sent only under the Coach's existing data consent. Summary numbers only.
 */
internal object WimHofCoachContext {

    fun block(ctx: Context, days: List<DailyMetric>): String? =
        summary(WimHofStore.sessions(ctx), mornings(days), LocalDate.now(), ZoneId.systemDefault())

    /** The daily rows as mornings: Charge is `recovery`, HRV is `avgHrv`. */
    fun mornings(days: List<DailyMetric>): List<WimHofEffect.Morning> = days.mapNotNull { d ->
        runCatching { LocalDate.parse(d.day) }.getOrNull()?.let { WimHofEffect.Morning(it, d.recovery, d.avgHrv) }
    }

    fun sessionDay(s: WimHof.Session, zone: ZoneId): LocalDate =
        Instant.ofEpochSecond(s.startedAt).atZone(zone).toLocalDate()

    /** Pure: the block, or null with no sessions in the last 60 days. */
    internal fun summary(
        sessions: List<WimHof.Session>,
        mornings: List<WimHofEffect.Morning>,
        today: LocalDate,
        zone: ZoneId,
    ): String? {
        val recent = sessions.filter { !sessionDay(it, zone).isBefore(today.minusDays(60)) }
        if (recent.isEmpty()) return null
        val last30 = recent.count { !sessionDay(it, zone).isBefore(today.minusDays(30)) }
        val last = recent.last()
        val lastFive = recent.takeLast(5).map { it.best }
        val prevFive = recent.dropLast(5).takeLast(5).map { it.best }
        val drops = recent.flatMap { WimHof.holdDrops(it.hr, it.segments).filterNotNull() }
        val effect = WimHofEffect.compare(recent.map { sessionDay(it, zone) }.toSet(), mornings, today)
        fun f(v: Double) = String.format(Locale.US, "%.0f", v)
        fun sf(v: Double) = String.format(Locale.US, "%+.0f", v)
        return buildString {
            append("Wim Hof breathing (user's own guided sessions):\n")
            append("$last30 sessions in the last 30 days; last on ${sessionDay(last, zone)} ")
            append("with holds ${last.retentionsSec.joinToString(", ") { WimHof.mmss(it) }}\n")
            append("personal best hold ${WimHof.mmss(WimHof.personalBest(sessions))}; ")
            append("average best hold of the last ${lastFive.size} sessions ${WimHof.mmss(lastFive.average().toInt())}")
            if (prevFive.isNotEmpty()) append(" (the ${prevFive.size} before: ${WimHof.mmss(prevFive.average().toInt())})")
            if (drops.isNotEmpty()) append("\nheart rate fell on average ${f(drops.average())} bpm during holds")
            if (effect != null) {
                append("\nnext-morning Charge after breathing days ${effect.chargeAfter?.let { f(it) } ?: "n/a"} vs ")
                append("${effect.chargeOther?.let { f(it) } ?: "n/a"} on other days")
                effect.hrvDiff?.let { append("; HRV ${sf(it)} ms") }
                append(" (${effect.afterDays} vs ${effect.otherDays} mornings; an association, not proof)")
            }
        }
    }
}
