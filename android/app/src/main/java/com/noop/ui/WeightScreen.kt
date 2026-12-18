package com.noop.ui

import android.app.DatePickerDialog
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.noop.analytics.WeightStats
import com.noop.data.WeightEntry
import com.noop.data.WeightGoal
import com.noop.data.WeightStore
import com.noop.data.WeightValidation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

// MARK: - Weight tracker
//
// One weigh-in a day: a big logger at the top, the smoothed trend (so water swings don't hide real
// progress), goal progress with a projected date, a dot-matrix chart and the history. Weigh-ins live in
// [WeightStore] (its own on-device file, included in .noopbak backups); the latest one also becomes the
// profile weight used for calorie estimates, unless Health Connect owns that number.

private enum class WeightRange(val days: Int?, val label: String) {
    MONTH(30, "30 days"),
    QUARTER(90, "90 days"),
    YEAR(365, "Year"),
    ALL(null, "All"),
}

/** Display helpers for the body unit the wearer picked in Settings > Units. */
private class WeightUnit(val imperial: Boolean) {
    val label = if (imperial) "lb" else "kg"
    fun show(kg: Double): Double = if (imperial) WeightStats.kgToLb(kg) else kg
    fun toKg(v: Double): Double = if (imperial) WeightStats.lbToKg(v) else v
    fun fmt(kg: Double): String = String.format(Locale.getDefault(), "%.1f", show(kg))
    fun signed(kgDelta: Double): String {
        val v = show(kgDelta)
        val r = (v * 10).roundToInt() / 10.0
        return when {
            r > 0 -> String.format(Locale.getDefault(), "+%.1f", r)
            r < 0 -> String.format(Locale.getDefault(), "−%.1f", -r)
            else -> "0.0"
        }
    }
}

private val dayFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())
private val shortFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())

@Composable
fun WeightScreen(vm: AppViewModel) {
    val ctx = LocalContext.current
    val store = remember { WeightStore.get(ctx) }
    val scope = rememberCoroutineScope()
    val zone = remember { ZoneId.systemDefault() }
    val unit = remember { WeightUnit(UnitPrefs.system(ctx) == UnitSystem.IMPERIAL) }

    var refresh by remember { mutableIntStateOf(0) }
    var entries by remember { mutableStateOf<List<WeightEntry>>(emptyList()) }
    var goal by remember { mutableStateOf<WeightGoal?>(null) }
    var range by remember { mutableStateOf(WeightRange.QUARTER) }
    var logDay by remember { mutableStateOf(LocalDate.now(zone)) }
    var input by remember { mutableStateOf("") }
    var inputError by remember { mutableStateOf<String?>(null) }
    var showGoal by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<WeightEntry?>(null) }
    var savedFlash by remember { mutableStateOf(false) }

    // Boop: read the scale from a photo (same opt-in, own-key flow as blood pressure). The result only
    // fills the logger; the wearer checks it and taps Save.
    val weightPrefs = remember { ctx.getSharedPreferences("noop_weight_prefs", android.content.Context.MODE_PRIVATE) }
    var photoConsent by remember { mutableStateOf(weightPrefs.getBoolean("photo_consent", false)) }
    var photoBusy by remember { mutableStateOf(false) }
    var photoNote by remember { mutableStateOf<String?>(null) }
    var photoProblem by remember { mutableStateOf<String?>(null) }
    var showPhotoConsent by remember { mutableStateOf(false) }
    var showPhotoChoice by remember { mutableStateOf(false) }
    val captureFile = remember { java.io.File(java.io.File(ctx.cacheDir, "bp_photos").apply { mkdirs() }, "scale.jpg") }
    val captureUri = remember { androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", captureFile) }
    fun readScale(uri: android.net.Uri) {
        photoBusy = true; photoNote = null
        scope.launch {
            try {
                val res = com.noop.ai.WeightPhotoReader.read(ctx, uri, unit.imperial)
                input = String.format(Locale.US, "%.1f", unit.show(res.kg))
                inputError = null; savedFlash = false
                photoNote = "Read ${unit.fmt(res.kg)} ${unit.label} from the photo. Check it, then tap Save."
            } catch (e: Exception) {
                photoProblem = e.message ?: "Something went wrong reading the photo."
            } finally {
                photoBusy = false
                runCatching { captureFile.delete() }
            }
        }
    }
    val takeScalePhoto = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.TakePicture(),
    ) { ok -> if (ok) readScale(captureUri) }
    val pickScalePhoto = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia(),
    ) { uri -> if (uri != null) readScale(uri) }
    fun startScalePhoto() {
        when {
            !com.noop.ai.BpPhotoReader.isConfigured(ctx) -> photoProblem =
                "Reading a photo uses the AI provider you set up for Coach (your own key). Set Coach up first, or type the weight."
            !photoConsent -> showPhotoConsent = true
            else -> showPhotoChoice = true
        }
    }

    LaunchedEffect(refresh) {
        val loaded = withContext(Dispatchers.IO) { store.entries() to store.goal() }
        entries = loaded.first
        goal = loaded.second
    }

    val today = LocalDate.now(zone)
    val points = remember(entries) { WeightStats.trend(entries.map { it.day to it.kg }) }
    val byDay = remember(entries) { entries.associateBy { it.day } }
    val todayEntry = byDay[today.toString()]
    val latest = entries.lastOrNull()
    val trendNow = WeightStats.trendOn(points, today)
    val weekChange = WeightStats.change(points, today, 7)
    val monthChange = WeightStats.change(points, today, 30)
    val avg7 = WeightStats.average(points, today, 7)
    val rate = WeightStats.weeklyRate(points, today)
    val streak = WeightStats.streak(points.map { it.day }.toSet(), today)

    // Prefill the logger with the selected day's weigh-in, else the latest one, so a small change is
    // two taps on +/−.
    LaunchedEffect(entries, logDay) {
        val base = byDay[logDay.toString()]?.kg ?: latest?.kg
            ?: withContext(Dispatchers.IO) { ProfileStore.from(ctx).weightKg }
        input = base?.let { String.format(Locale.US, "%.1f", unit.show(it)) } ?: ""
        inputError = null
    }

    fun save() {
        val v = input.replace(',', '.').toDoubleOrNull()
        val kg = v?.let { unit.toKg(it) }
        val problem = WeightValidation.problemKg(kg)
        if (problem != null || kg == null) { inputError = problem; return }
        scope.launch {
            withContext(Dispatchers.IO) {
                store.log(WeightEntry(logDay.toString(), (kg * 100).roundToInt() / 100.0))
                // The newest weigh-in is the body weight every calorie estimate uses, unless the wearer
                // chose to take weight from Health Connect.
                val profile = ProfileStore.from(ctx)
                val newest = store.latest()
                if (!profile.useHealthConnectWeight && newest != null) profile.weightKg = newest.kg
            }
            savedFlash = true
            refresh++
        }
    }

    ScreenScaffold(title = "Weight") {
        HubTabs(Destination.Weight, HubTabSets.health)

        HeroCard(
            unit = unit, latest = latest, todayLogged = todayEntry != null, trendNow = trendNow,
            weekChange = weekChange, goal = goal, rate = rate, today = today,
        )

        LoggerCard(
            unit = unit, day = logDay, today = today, input = input, error = inputError,
            hasEntry = byDay[logDay.toString()] != null, saved = savedFlash,
            onInput = { input = it; inputError = null; savedFlash = false },
            onStep = { delta ->
                val cur = input.replace(',', '.').toDoubleOrNull() ?: latest?.let { unit.show(it.kg) } ?: return@LoggerCard
                input = String.format(Locale.US, "%.1f", ((cur + delta) * 10).roundToInt() / 10.0)
                inputError = null; savedFlash = false
            },
            onPickDay = {
                DatePickerDialog(ctx, { _, y, m, d ->
                    val picked = LocalDate.of(y, m + 1, d)
                    logDay = if (picked.isAfter(today)) today else picked
                    savedFlash = false
                }, logDay.year, logDay.monthValue - 1, logDay.dayOfMonth).apply {
                    datePicker.maxDate = System.currentTimeMillis()
                }.show()
            },
            onSave = { save(); photoNote = null },
        )
        NoopButton(
            text = if (photoBusy) "Reading the scale…" else "Weigh-in from photo",
            leadingIcon = Icons.Filled.CameraAlt,
            kind = NoopButtonKind.Secondary,
            fullWidth = true,
            enabled = !photoBusy,
        ) { startScalePhoto() }
        photoNote?.let { Text(it, style = NoopType.footnote, color = Palette.textSecondary) }

        if (points.isNotEmpty()) {
            SegmentedPillControl(
                items = WeightRange.entries.toList(),
                selection = range,
                label = { it.label },
                onSelect = { range = it },
                adaptsToAvailableWidth = true,
            )
            val from = range.days?.let { today.minusDays((it - 1).toLong()) } ?: points.first().day
            val shown = points.filter { !it.day.isBefore(from) }
            NoopCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    WeightCardTitle("Trend", trailing = "${shown.size} weigh-in${if (shown.size == 1) "" else "s"}")
                    if (shown.isEmpty()) {
                        Text("No weigh-ins in this period.", style = NoopType.body, color = Palette.textSecondary,
                            modifier = Modifier.padding(vertical = 18.dp))
                    } else {
                        WeightChart(shown, from, today, goal?.targetKg, unit, Modifier.fillMaxWidth().height(210.dp))
                        Row(Modifier.fillMaxWidth()) {
                            Text(from.format(shortFmt), style = NoopType.footnote, color = Palette.textTertiary,
                                modifier = Modifier.weight(1f))
                            Text(today.format(shortFmt), style = NoopType.footnote, color = Palette.textTertiary)
                        }
                        Text("Dots are your weigh-ins; the traced line is your trend weight, which smooths out " +
                            "day-to-day water swings.", style = NoopType.footnote, color = Palette.textTertiary)
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                StatTile("7-day average", avg7?.let { unit.fmt(it) } ?: "—", unit.label, Modifier.weight(1f))
                StatTile("Weekly rate", rate?.let { unit.signed(it) } ?: "—", if (rate != null) "${unit.label}/wk" else "",
                    Modifier.weight(1f), tone = changeTone(rate, goal, trendNow))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                StatTile("Last 30 days", monthChange?.let { unit.signed(it) } ?: "—", if (monthChange != null) unit.label else "",
                    Modifier.weight(1f), tone = changeTone(monthChange, goal, trendNow))
                StatTile("Streak", "$streak", if (streak == 1) "day" else "days", Modifier.weight(1f))
            }
        }

        GoalCard(unit = unit, goal = goal, trendNow = trendNow, onEdit = { showGoal = true })

        if (entries.isNotEmpty()) HistoryCard(unit, entries.asReversed().take(30)) { editing = it }

        ReminderCard()

        Text(
            "Weigh in at the same time each day, ideally in the morning after the bathroom and before eating. " +
                "Your latest weigh-in also updates your profile weight for calorie estimates. Weigh-ins stay on " +
                "this phone and are included in your backups.",
            style = NoopType.footnote, color = Palette.textTertiary,
        )
        Spacer(Modifier.height(12.dp))
    }

    if (showPhotoConsent) {
        AlertDialog(
            onDismissRequest = { showPhotoConsent = false },
            title = { Text("Read scale photos with Coach AI?") },
            text = {
                Text("To read the number, the photo is sent to ${com.noop.ai.BpPhotoReader.providerName(ctx)} using the key " +
                    "you set up for Coach. Only the photo is sent: no name, no other health data. You check the number " +
                    "before anything is saved.")
            },
            confirmButton = {
                TextButton(onClick = {
                    photoConsent = true; weightPrefs.edit().putBoolean("photo_consent", true).apply()
                    showPhotoConsent = false; showPhotoChoice = true
                }) { Text("Allow") }
            },
            dismissButton = { TextButton(onClick = { showPhotoConsent = false }) { Text("Not now") } },
        )
    }

    if (showPhotoChoice) {
        AlertDialog(
            onDismissRequest = { showPhotoChoice = false },
            title = { Text("Photo of the scale") },
            text = { Text("Fill the frame with the display and avoid glare for the best read.") },
            confirmButton = {
                TextButton(onClick = { showPhotoChoice = false; takeScalePhoto.launch(captureUri) }) { Text("Camera") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showPhotoChoice = false
                    pickScalePhoto.launch(androidx.activity.result.PickVisualMediaRequest(
                        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Text("Gallery") }
            },
        )
    }

    photoProblem?.let { msg ->
        AlertDialog(
            onDismissRequest = { photoProblem = null },
            title = { Text("Couldn't read the photo") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { photoProblem = null }) { Text("OK") } },
        )
    }

    if (showGoal) {
        GoalDialog(
            unit = unit,
            current = goal,
            startKg = trendNow ?: latest?.kg,
            onDismiss = { showGoal = false },
            onSave = { g ->
                scope.launch {
                    withContext(Dispatchers.IO) { store.setGoal(g) }
                    showGoal = false
                    refresh++
                }
            },
        )
    }

    editing?.let { e ->
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(LocalDate.parse(e.day).format(dayFmt)) },
            text = { Text("${unit.fmt(e.kg)} ${unit.label}. Delete this weigh-in, or pick the day above to change it.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { store.delete(e.day) }
                        editing = null
                        refresh++
                    }
                }) { Text("Delete", color = Palette.statusCritical) }
            },
            dismissButton = {
                TextButton(onClick = { logDay = LocalDate.parse(e.day); editing = null }) { Text("Edit") }
            },
        )
    }
}

/** Green when the change moves toward the goal (or down with no goal), amber when it moves away. */
private fun changeTone(delta: Double?, goal: WeightGoal?, trendNow: Double?): Color? {
    if (delta == null || abs(delta) < 0.05) return null
    val wantsDown = goal?.let { g -> trendNow?.let { g.targetKg < it } ?: (g.targetKg < g.startKg) } ?: true
    return if ((delta < 0) == wantsDown) Palette.statusPositive else Palette.statusWarning
}

@Composable
private fun HeroCard(
    unit: WeightUnit,
    latest: WeightEntry?,
    todayLogged: Boolean,
    trendNow: Double?,
    weekChange: Double?,
    goal: WeightGoal?,
    rate: Double?,
    today: LocalDate,
) {
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Overline(if (latest == null) "Weight" else if (todayLogged) "Today" else "Last weigh-in",
                    modifier = Modifier.weight(1f))
                StatePill(if (todayLogged) "Logged" else "Not logged today",
                    tone = if (todayLogged) StrandTone.Positive else StrandTone.Neutral)
            }
            if (latest == null) {
                Text("Log your first weigh-in below. From the second day you'll see a trend.",
                    style = NoopType.body, color = Palette.textSecondary)
                return@Column
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Text(unit.fmt(latest.kg), style = NoopType.number(56f, weight = FontWeight.Light), color = Palette.textPrimary)
                Text(" ${unit.label}", style = NoopType.title2, color = Palette.textTertiary, modifier = Modifier.padding(bottom = 10.dp))
            }
            if (!todayLogged) {
                Text(LocalDate.parse(latest.day).format(dayFmt), style = NoopType.footnote, color = Palette.textTertiary)
            }
            if (trendNow != null) {
                val wk = weekChange?.let { "  ·  ${unit.signed(it)} ${unit.label} this week" } ?: ""
                Text("Trend ${unit.fmt(trendNow)} ${unit.label}$wk", style = NoopType.subhead, color = Palette.textSecondary)
            }
            if (goal != null && trendNow != null) {
                val frac = WeightStats.goalProgress(goal.startKg, goal.targetKg, trendNow)
                LiquidTube(frac = frac, tint = Palette.chargeColor, modifier = Modifier.fillMaxWidth())
                val left = abs(trendNow - goal.targetKg)
                val reached = frac >= 1.0 || left < 0.05
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        if (reached) "Goal reached" else "${unit.fmt(left)} ${unit.label} to go",
                        style = NoopType.caption, color = Palette.textPrimary, modifier = Modifier.weight(1f),
                    )
                    Text("${(frac * 100).roundToInt()}% · goal ${unit.fmt(goal.targetKg)}", style = NoopType.caption,
                        color = Palette.textTertiary)
                }
                if (!reached) {
                    val eta = WeightStats.projectedGoalDay(trendNow, goal.targetKg, rate, today)
                    Text(
                        when {
                            eta != null -> "At your current pace you'll reach it around ${eta.format(dayFmt)} " +
                                "(${ChronoUnit.WEEKS.between(today, eta).coerceAtLeast(0)} weeks)."
                            rate == null -> "Keep logging: a projected date appears after a week or so of weigh-ins."
                            else -> "Your trend isn't moving toward the goal yet."
                        },
                        style = NoopType.footnote, color = Palette.textTertiary,
                    )
                }
            }
        }
    }
}

@Composable
private fun LoggerCard(
    unit: WeightUnit,
    day: LocalDate,
    today: LocalDate,
    input: String,
    error: String?,
    hasEntry: Boolean,
    saved: Boolean,
    onInput: (String) -> Unit,
    onStep: (Double) -> Unit,
    onPickDay: () -> Unit,
    onSave: () -> Unit,
) {
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                WeightCardTitle(if (hasEntry) "Update weigh-in" else "Log weigh-in", modifier = Modifier.weight(1f))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(Palette.surfaceRaised)
                        .border(1.dp, Palette.hairline, RoundedCornerShape(50))
                        .clickable(role = Role.Button, onClick = onPickDay)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Icon(Icons.Filled.CalendarMonth, contentDescription = null, tint = Palette.textSecondary,
                        modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        when (day) {
                            today -> "Today"
                            today.minusDays(1) -> "Yesterday"
                            else -> day.format(dayFmt)
                        },
                        style = NoopType.caption, color = Palette.textPrimary,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth()) {
                StepButton(Icons.Filled.Remove, "Decrease by 0.1") { onStep(-0.1) }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(Palette.surfaceOverlay)
                        .border(1.dp, if (error != null) Palette.statusCritical else Palette.hairline, RoundedCornerShape(18.dp))
                        .padding(vertical = 10.dp),
                ) {
                    BasicTextField(
                        value = input,
                        onValueChange = { v -> onInput(v.filter { it.isDigit() || it == '.' || it == ',' }.take(6)) },
                        singleLine = true,
                        textStyle = NoopType.number(40f).copy(color = Palette.textPrimary, textAlign = TextAlign.Center),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        cursorBrush = SolidColor(Palette.accent),
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Weight in ${unit.label}" },
                    )
                    Text(unit.label, style = NoopType.footnote, color = Palette.textTertiary)
                }
                StepButton(Icons.Filled.Add, "Increase by 0.1") { onStep(0.1) }
            }
            if (error != null) Text(error, style = NoopType.footnote, color = Palette.statusCritical)
            NoopButton(
                text = when {
                    saved -> "Saved"
                    hasEntry -> "Update"
                    else -> "Save weigh-in"
                },
                leadingIcon = Icons.Filled.Check,
                kind = if (saved) NoopButtonKind.Secondary else NoopButtonKind.Primary,
                fullWidth = true,
                enabled = input.isNotBlank(),
            ) { onSave() }
        }
    }
}

@Composable
private fun StepButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(52.dp).clip(CircleShape).background(Palette.surfaceRaised)
            .border(1.dp, Palette.hairline, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
    ) {
        Icon(icon, contentDescription = null, tint = Palette.textPrimary, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun StatTile(label: String, value: String, unit: String, modifier: Modifier, tone: Color? = null) {
    Column(
        modifier = modifier.clip(RoundedCornerShape(20.dp)).frostedCardSurface(cornerRadius = 20.dp)
            .padding(horizontal = 14.dp, vertical = 14.dp).semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label.uppercase(Locale.getDefault()), style = NoopType.overline.copy(fontSize = 10.sp),
            color = Palette.textSecondary, maxLines = 1)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = NoopType.number(26f, weight = FontWeight.Light), color = tone ?: Palette.textPrimary, maxLines = 1)
            if (unit.isNotEmpty()) Text(" $unit", style = NoopType.caption, color = Palette.textTertiary,
                modifier = Modifier.padding(bottom = 3.dp), maxLines = 1)
        }
    }
}

@Composable
private fun GoalCard(unit: WeightUnit, goal: WeightGoal?, trendNow: Double?, onEdit: () -> Unit) {
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            WeightCardTitle("Goal")
            if (goal == null) {
                Text("Set a target weight to see your progress, how much is left and when you're on pace to get there.",
                    style = NoopType.body, color = Palette.textSecondary)
                NoopButton("Set a goal", leadingIcon = Icons.Filled.Flag, kind = NoopButtonKind.Secondary,
                    fullWidth = true, enabled = trendNow != null) { onEdit() }
                if (trendNow == null) Text("Log a weigh-in first.", style = NoopType.footnote, color = Palette.textTertiary)
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GoalFigure("Start", "${unit.fmt(goal.startKg)} ${unit.label}",
                        LocalDate.parse(goal.startDay).format(shortFmt), Modifier.weight(1f))
                    GoalFigure("Now", trendNow?.let { "${unit.fmt(it)} ${unit.label}" } ?: "—", "trend", Modifier.weight(1f))
                    GoalFigure("Target", "${unit.fmt(goal.targetKg)} ${unit.label}",
                        "${unit.signed(goal.targetKg - goal.startKg)} total", Modifier.weight(1f))
                }
                NoopButton("Change goal", leadingIcon = Icons.Filled.Flag, kind = NoopButtonKind.Tertiary, fullWidth = true) { onEdit() }
            }
        }
    }
}

@Composable
private fun GoalFigure(label: String, value: String, sub: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label.uppercase(Locale.getDefault()), style = NoopType.overline.copy(fontSize = 10.sp), color = Palette.textTertiary)
        Text(value, style = NoopType.headline, color = Palette.textPrimary, maxLines = 1)
        Text(sub, style = NoopType.footnote, color = Palette.textTertiary, maxLines = 1)
    }
}

@Composable
private fun GoalDialog(
    unit: WeightUnit,
    current: WeightGoal?,
    startKg: Double?,
    onDismiss: () -> Unit,
    onSave: (WeightGoal?) -> Unit,
) {
    var text by remember {
        mutableStateOf(current?.let { String.format(Locale.US, "%.1f", unit.show(it.targetKg)) } ?: "")
    }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (current == null) "Set a goal" else "Change goal") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Target weight in ${unit.label}. Progress is measured from your trend weight today.",
                    style = NoopType.body, color = Palette.textSecondary)
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.surfaceOverlay)
                        .border(1.dp, Palette.hairline, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    BasicTextField(
                        value = text,
                        onValueChange = { v -> text = v.filter { it.isDigit() || it == '.' || it == ',' }.take(6); error = null },
                        singleLine = true,
                        textStyle = NoopType.number(28f).copy(color = Palette.textPrimary),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        cursorBrush = SolidColor(Palette.accent),
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Target weight in ${unit.label}" },
                    )
                }
                error?.let { Text(it, style = NoopType.footnote, color = Palette.statusCritical) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val kg = text.replace(',', '.').toDoubleOrNull()?.let { unit.toKg(it) }
                val problem = WeightValidation.problemKg(kg)
                val start = startKg
                if (problem != null || kg == null || start == null) { error = problem ?: "Log a weigh-in first."; return@TextButton }
                // Keep the original starting point when only the target changes.
                val keepStart = current != null
                onSave(WeightGoal(
                    targetKg = (kg * 100).roundToInt() / 100.0,
                    startKg = if (keepStart) current!!.startKg else (start * 100).roundToInt() / 100.0,
                    startDay = if (keepStart) current!!.startDay else LocalDate.now().toString(),
                ))
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (current != null) TextButton(onClick = { onSave(null) }) { Text("Clear", color = Palette.statusCritical) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun HistoryCard(unit: WeightUnit, newestFirst: List<WeightEntry>, onOpen: (WeightEntry) -> Unit) {
    NoopCard(padding = 0.dp) {
        Column {
            Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp)) { WeightCardTitle("History") }
            newestFirst.forEachIndexed { i, e ->
                if (i > 0) Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(1.dp).background(Palette.hairline))
                val prev = newestFirst.getOrNull(i + 1)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpen(e) }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                ) {
                    Text(LocalDate.parse(e.day).format(dayFmt), style = NoopType.body, color = Palette.textPrimary,
                        modifier = Modifier.weight(1f))
                    if (prev != null) {
                        val d = e.kg - prev.kg
                        Text("${unit.signed(d)}  ", style = NoopType.caption,
                            color = if (abs(d) < 0.05) Palette.textTertiary else if (d < 0) Palette.statusPositive else Palette.statusWarning)
                    }
                    Text("${unit.fmt(e.kg)} ${unit.label}", style = NoopType.headline, color = Palette.textPrimary)
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun WeightCardTitle(title: String, modifier: Modifier = Modifier, trailing: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.fillMaxWidth()) {
        Text(title.uppercase(Locale.getDefault()), style = NoopType.overline, color = Palette.textSecondary,
            modifier = Modifier.weight(1f))
        if (trailing != null) Text(trailing, style = NoopType.caption, color = Palette.textTertiary)
    }
}

// MARK: - chart

private fun DrawScope.weightDottedLine(y: Float, x0: Float, x1: Float, color: Color, step: Float, radius: Float) {
    var x = x0
    while (x <= x1) { drawCircle(color, radius, Offset(x, y)); x += step }
}

private fun DrawScope.weightAxisLabel(text: String, x: Float, y: Float, color: Color) {
    val paint = android.graphics.Paint().apply { this.color = color.toArgb(); textSize = 9.5.sp.toPx(); isAntiAlias = true }
    drawContext.canvas.nativeCanvas.drawText(text, x, y + paint.textSize / 3f, paint)
}

@Composable
private fun WeightChart(
    points: List<WeightStats.Point>,
    from: LocalDate,
    to: LocalDate,
    goalKg: Double?,
    unit: WeightUnit,
    modifier: Modifier,
) {
    val dotC = Palette.textSecondary
    val trendC = Palette.chargeColor
    val goalC = Palette.statusPositive
    val grid = Palette.hairlineStrong
    val label = Palette.textTertiary
    Canvas(modifier.semantics { contentDescription = "Weight trend, ${points.size} weigh-ins" }) {
        val vals = points.flatMap { listOf(unit.show(it.kg), unit.show(it.trendKg)) }
        var lo = floor((vals.min() - 1.0))
        var hi = ceil((vals.max() + 1.0))
        // Show the goal line when it is within reach of the plotted range.
        val goal = goalKg?.let { unit.show(it) }
        if (goal != null && goal >= lo - 6 && goal <= hi + 6) { lo = minOf(lo, floor(goal - 0.5)); hi = maxOf(hi, ceil(goal + 0.5)) }
        if (hi - lo < 4) { val mid = (hi + lo) / 2; lo = floor(mid - 2); hi = lo + 4 }
        val left = 34.dp.toPx(); val right = size.width - 4.dp.toPx()
        val top = 6.dp.toPx(); val bottom = size.height - 6.dp.toPx()
        val spanDays = maxOf(1L, ChronoUnit.DAYS.between(from, to)).toFloat()
        fun py(v: Double) = (bottom - ((v - lo) / (hi - lo)) * (bottom - top)).toFloat()
        fun px(d: LocalDate) = left + (ChronoUnit.DAYS.between(from, d).toFloat() / spanDays).coerceIn(0f, 1f) * (right - left)

        val gridStep = when { hi - lo > 30 -> 10.0; hi - lo > 12 -> 5.0; hi - lo > 6 -> 2.0; else -> 1.0 }
        var g = ceil(lo / gridStep) * gridStep
        while (g <= hi) {
            weightDottedLine(py(g), left, right, grid, 5.dp.toPx(), 0.8.dp.toPx())
            weightAxisLabel(String.format(Locale.getDefault(), "%.0f", g), 0f, py(g), label)
            g += gridStep
        }
        if (goal != null && goal in lo..hi) {
            weightDottedLine(py(goal), left, right, goalC.copy(alpha = 0.8f), 7.dp.toPx(), 1.4.dp.toPx())
        }
        val dotR = if (points.size > 120) 1.6.dp.toPx() else 2.6.dp.toPx()
        for (p in points) drawCircle(dotC.copy(alpha = 0.75f), dotR, Offset(px(p.day), py(unit.show(p.kg))))
        if (points.size >= 2) {
            with(DotMatrix) { dotTrace(points.map { Offset(px(it.day), py(unit.show(it.trendKg))) }, trendC) }
        }
    }
}

/** Today tile: latest weigh-in and the week's trend change. Opens the Weight screen. */
@Composable
internal fun WeightTodayTileContent(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val unit = remember { WeightUnit(UnitPrefs.system(ctx) == UnitSystem.IMPERIAL) }
    var latest by remember { mutableStateOf<WeightEntry?>(null) }
    var week by remember { mutableStateOf<Double?>(null) }
    var loggedToday by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val all = runCatching { withContext(Dispatchers.IO) { WeightStore.get(ctx).entries() } }.getOrDefault(emptyList())
        val today = LocalDate.now()
        latest = all.lastOrNull()
        loggedToday = all.lastOrNull()?.day == today.toString()
        week = WeightStats.change(WeightStats.trend(all.map { it.day to it.kg }), today, 7)
    }
    val l = latest
    TodayMiniTile(
        label = "WEIGHT",
        value = l?.let { unit.fmt(it.kg) } ?: "—",
        unit = if (l != null) " ${unit.label}" else null,
        caption = when {
            l == null -> "Log your weight"
            !loggedToday -> "Log today"
            week != null -> "${unit.signed(week!!)} ${unit.label} this week"
            else -> "Logged today"
        },
        onClick = { HubNav.navigate(Destination.Weight.route) },
        modifier = modifier,
    )
}

/** The compact half-width Today tile shared by Weight and Breathwork. */
@Composable
internal fun TodayMiniTile(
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

/** The daily weigh-in reminder: on/off and the time it comes. */
@Composable
private fun ReminderCard() {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(com.noop.alarm.WeighInReminder.enabled(ctx)) }
    var minute by remember { mutableIntStateOf(com.noop.alarm.WeighInReminder.minuteOfDay(ctx)) }
    val askPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) { on = true; com.noop.alarm.WeighInReminder.set(ctx, true, minute) }
    }
    fun needsPermission(): Boolean =
        android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
    val timeText = java.time.LocalTime.of(minute / 60, minute % 60)
        .format(DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT))
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Daily reminder", style = NoopType.body, color = Palette.textPrimary)
                    Text("A morning nudge to weigh in, skipped on days you've already logged.",
                        style = NoopType.footnote, color = Palette.textTertiary)
                }
                androidx.compose.material3.Switch(
                    checked = on,
                    onCheckedChange = { want ->
                        if (want && needsPermission()) {
                            askPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            on = want
                            com.noop.alarm.WeighInReminder.set(ctx, want, minute)
                        }
                    },
                    colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = Palette.accent),
                )
            }
            if (on) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .clickable(role = Role.Button) {
                            android.app.TimePickerDialog(ctx, { _, h, m ->
                                minute = h * 60 + m
                                com.noop.alarm.WeighInReminder.set(ctx, true, minute)
                            }, minute / 60, minute % 60, android.text.format.DateFormat.is24HourFormat(ctx)).show()
                        }
                        .padding(vertical = 6.dp),
                ) {
                    Text("Reminder time", style = NoopType.body, color = Palette.textSecondary, modifier = Modifier.weight(1f))
                    Text(timeText, style = NoopType.headline, color = Palette.accent)
                }
            }
        }
    }
}
