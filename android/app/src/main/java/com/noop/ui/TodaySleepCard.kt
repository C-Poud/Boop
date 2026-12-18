package com.noop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.noop.analytics.RestScorer
import com.noop.data.DailyMetric
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/** What the Today sleep card shows for one night. */
internal data class TodaySleepNight(val day: String, val asleepMin: Double, val score: Double?)

/**
 * The night to show on Today for [selectedDayKey]: the newest day on or before it with time asleep,
 * so a day with no sleep yet still shows the night that led into it. Null with no sleep at all.
 */
internal fun todaySleepNight(days: List<DailyMetric>, selectedDayKey: String): TodaySleepNight? {
    val d = days.lastOrNull { it.day <= selectedDayKey && (it.totalSleepMin ?: 0.0) > 0.0 } ?: return null
    return TodaySleepNight(d.day, d.totalSleepMin!!, runCatching { RestScorer.restFromDaily(d) }.getOrNull())
}

/** "6h 43m" for 403 minutes. */
internal fun asleepLabel(min: Double): String {
    val total = min.roundToInt()
    return "${total / 60}h ${String.format(java.util.Locale.ROOT, "%02d", total % 60)}m"
}

/**
 * Boop: the Sleep screen's Rest hero, on Today. The night's Rest score as a particle sphere on the left;
 * time asleep, the score word and which night it was on the right, with a dotted band of time asleep
 * against eight hours. Both columns share one height, so the big number lines up with the top of the
 * sphere and the band with its REST label. Tap opens Sleep.
 */
@Composable
internal fun TodaySleepCard(days: List<DailyMetric>, selectedDayKey: String, onOpenSleep: () -> Unit) {
    val night = todaySleepNight(days, selectedDayKey) ?: return
    val score = night.score
    val ago = runCatching {
        ChronoUnit.DAYS.between(LocalDate.parse(night.day), LocalDate.parse(selectedDayKey)).toInt().coerceAtLeast(0)
    }.getOrDefault(0)
    val label = nightRelativeLabel(ago)
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(shape)
            .background(Palette.heroFill, shape)
            .border(1.dp, Palette.heroBorder, shape)
            .clickable(role = Role.Button, onClickLabel = "Open Sleep", onClick = onOpenSleep)
            .padding(horizontal = 20.dp, vertical = 18.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "Sleep, ${asleepLabel(night.asleepMin)} asleep, $label" +
                    (score?.let { ", Rest ${it.roundToInt()}, ${sleepScoreWord(it)}" } ?: "")
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val clock = rememberDotClock()
            Box(modifier = Modifier.size(104.dp), contentAlignment = Alignment.Center) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    with(DotMatrix) {
                        particleSphere(
                            fill = ((score ?: 0.0) / 100.0).coerceIn(0.0, 1.0),
                            color = if (score != null) Palette.restColor else Palette.textTertiary,
                            now = clock.value,
                        )
                    }
                }
                Text(
                    score?.roundToInt()?.toString() ?: "—",
                    style = NoopType.number(40f, weight = FontWeight.Light),
                    color = if (score != null) Palette.textPrimary else Palette.textTertiary,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
            Text("REST", style = NoopType.overline, color = Palette.textSecondary)
        }
        Box(Modifier.padding(start = 20.dp).fillMaxHeight().weight(1f)) {
            Column(Modifier.fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("ASLEEP · ${label.uppercase()}", style = NoopType.overline, color = Palette.textTertiary, maxLines = 1)
                    Text(
                        asleepLabel(night.asleepMin),
                        style = NoopType.number(38f, weight = FontWeight.Light),
                        color = Palette.textPrimary,
                        maxLines = 1,
                    )
                    if (score != null) {
                        Text(sleepScoreWord(score), style = NoopType.subhead, color = Palette.restBright)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("of an 8h night", style = NoopType.footnote, color = Palette.textTertiary)
                    Canvas(modifier = Modifier.fillMaxWidth().height(12.dp)) {
                        with(DotMatrix) {
                            dotBand((night.asleepMin / 480.0).coerceIn(0.0, 1.0), Palette.restColor,
                                Palette.textPrimary.copy(alpha = 0.14f))
                        }
                    }
                }
            }
        }
    }
}
