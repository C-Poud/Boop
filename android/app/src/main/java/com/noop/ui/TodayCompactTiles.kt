package com.noop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.noop.data.BloodPressureStore
import com.noop.data.BpReading
import com.noop.data.DailyMetric
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Days the Journal tile counts back over, today included. */
private const val TODAY_JOURNAL_TILE_DAYS = 7

/**
 * Redesign: the bottom row of Today, two half-width tiles side by side. Blood pressure shows the latest
 * reading (or an invitation to add one); Journal shows how many of the last [TODAY_JOURNAL_TILE_DAYS] days
 * carry an entry. Each tile opens its screen. Read-only: neither tile writes anything.
 */
@Composable
internal fun TodayBpJournalTiles(
    viewModel: AppViewModel,
    days: List<DailyMetric>,
    onOpenBloodPressure: () -> Unit,
    onOpenJournal: () -> Unit,
) {
    val ctx = LocalContext.current
    var latest by remember { mutableStateOf<BpReading?>(null) }
    LaunchedEffect(days) {
        latest = runCatching {
            withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis() / 1000
                BloodPressureStore.get(ctx).readings(BloodPressureStore.SELF_ID, now - 90L * 86400).lastOrNull()
            }
        }.getOrNull()
    }
    val dayKeys = remember { (TODAY_JOURNAL_TILE_DAYS - 1 downTo 0).map { journalDayKey(it.toLong()) } }
    var logged by remember { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(days) {
        logged = runCatching {
            viewModel.repo.journal(JOURNAL_DEVICE_ID, dayKeys.first(), dayKeys.last()).map { it.day }.toSet()
        }.getOrNull()
    }
    // Boop: weight and Wim Hof sit in a row above blood pressure and journal.
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        WeightTodayTileContent(modifier = Modifier.weight(1f))
        BreathworkTodayTileContent(modifier = Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        val bp = latest
        CompactTodayTile(
            label = "BLOOD PRESSURE",
            value = bp?.let { "${it.systolic}/${it.diastolic}" } ?: "—",
            unit = if (bp != null) null else null,
            caption = if (bp != null) "mmHg" else "Add a reading",
            onClick = onOpenBloodPressure,
            modifier = Modifier.weight(1f),
        )
        val count = logged?.count { it in dayKeys } ?: 0
        val todayLogged = logged?.contains(dayKeys.last()) == true
        CompactTodayTile(
            label = "JOURNAL",
            value = "$count",
            unit = " / $TODAY_JOURNAL_TILE_DAYS days",
            caption = if (todayLogged) "Logged today" else "Log today",
            onClick = onOpenJournal,
            modifier = Modifier.weight(1f),
        )
    }
    }
}

@Composable
private fun CompactTodayTile(
    label: String, value: String, unit: String?, caption: String,
    onClick: () -> Unit, modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .frostedCardSurface(cornerRadius = 20.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp)
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, style = NoopType.overline.copy(fontSize = 10.sp), color = Palette.textSecondary, maxLines = 1)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = NoopType.number(24f, weight = FontWeight.Light), color = Palette.textPrimary, maxLines = 1)
            if (unit != null) Text(unit, style = NoopType.caption, color = Palette.textTertiary,
                modifier = Modifier.padding(bottom = 3.dp), maxLines = 1)
        }
        Text(caption, style = NoopType.footnote, color = Palette.textTertiary, maxLines = 1)
    }
}