package com.noop.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.noop.ai.BpPhotoReader
import com.noop.analytics.BloodPressureStats
import com.noop.analytics.BloodPressureStats.DayMean
import com.noop.data.BloodPressureStore
import com.noop.data.BpPerson
import com.noop.data.BpReading
import com.noop.data.BpSource
import com.noop.data.BpValidation
import com.noop.data.DailyMetric
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

// MARK: - Blood Pressure tracker
//
// A home-cuff logbook for the wearer and family members: manual entry, photo reading through the Coach's
// AI provider (opt-in, confirm-before-save), trend charts in the dot-matrix style, morning/evening and
// time-of-day patterns, links to the wearer's own strap data, and CSV/PDF export. Readings live in
// [BloodPressureStore] (its own on-device file); family members' readings never touch any score.

/** Per-device preferences for the tracker. */
internal object BpPrefs {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("noop_bp_prefs", Context.MODE_PRIVATE)
    fun showCategories(ctx: Context) = prefs(ctx).getBoolean("show_categories", false)
    fun setShowCategories(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("show_categories", on).apply()
    fun photoConsent(ctx: Context) = prefs(ctx).getBoolean("photo_consent", false)
    fun setPhotoConsent(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("photo_consent", on).apply()
    fun labBookImported(ctx: Context) = prefs(ctx).getBoolean("labbook_imported", false)
    fun setLabBookImported(ctx: Context) = prefs(ctx).edit().putBoolean("labbook_imported", true).apply()
}

private enum class BpRange(val days: Int, val label: String, val vs: String) {
    WEEK(7, "7 Day", "vs previous week"),
    MONTH(30, "Month", "vs previous month"),
    HALF(182, "6 Month", "vs previous 6 months"),
    YEAR(365, "Year", "vs previous year"),
}

/** What the entry sheet is editing: an existing reading, or a new one (optionally prefilled from a photo). */
private data class BpEditor(
    val existing: BpReading? = null,
    val prefill: BpPhotoReader.Result? = null,
    val source: BpSource = BpSource.MANUAL,
    val takenAt: Long = System.currentTimeMillis() / 1000,
)

private val sysColor: Color get() = Palette.metricRose
private val diaColor: Color get() = Palette.metricCyan
private val compareColor: Color get() = Palette.metricAmber

/** Copy the Lab Book's paired BP markers into "Me" once, so earlier entries appear in the tracker. */
private suspend fun importLabBookOnce(ctx: Context, vm: AppViewModel, store: BloodPressureStore) {
    if (BpPrefs.labBookImported(ctx)) return
    runCatching {
        val dev = "my-whoop"
        val sys = vm.repo.labMarkersByKey(dev, "bp_systolic")
        val dia = vm.repo.labMarkersByKey(dev, "bp_diastolic").associateBy { it.takenAt }
        val pul = vm.repo.labMarkersByKey(dev, "resting_pulse").associateBy { it.takenAt }
        val rows = sys.mapNotNull { s ->
            val sv = s.value?.roundToInt() ?: return@mapNotNull null
            val dv = dia[s.takenAt]?.value?.roundToInt() ?: return@mapNotNull null
            val pv = pul[s.takenAt]?.value?.roundToInt()
            if (BpValidation.problem(sv, dv, pv) != null) return@mapNotNull null
            BpReading(personId = BloodPressureStore.SELF_ID, takenAt = s.takenAt, systolic = sv, diastolic = dv,
                pulse = pv, note = s.note, source = BpSource.LAB_BOOK)
        }
        store.insertAllSkippingDuplicates(rows)
        BpPrefs.setLabBookImported(ctx)
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BloodPressureScreen(vm: AppViewModel) {
    val ctx = LocalContext.current
    val store = remember { BloodPressureStore.get(ctx) }
    val scope = rememberCoroutineScope()
    val zone = remember { ZoneId.systemDefault() }

    var refresh by remember { mutableIntStateOf(0) }
    var people by remember { mutableStateOf<List<BpPerson>>(emptyList()) }
    var personId by remember { mutableStateOf(BloodPressureStore.SELF_ID) }
    var all by remember { mutableStateOf<List<BpReading>>(emptyList()) }
    var compareId by remember { mutableStateOf<String?>(null) }
    var compareAll by remember { mutableStateOf<List<BpReading>>(emptyList()) }
    var range by remember { mutableStateOf(BpRange.MONTH) }
    var showCategories by remember { mutableStateOf(BpPrefs.showCategories(ctx)) }
    var photoConsent by remember { mutableStateOf(BpPrefs.photoConsent(ctx)) }
    var editor by remember { mutableStateOf<BpEditor?>(null) }
    var message by remember { mutableStateOf<Pair<String, String>?>(null) }
    var photoBusy by remember { mutableStateOf(false) }
    var showPhotoChoice by remember { mutableStateOf(false) }
    var showConsent by remember { mutableStateOf(false) }
    var showAddPerson by remember { mutableStateOf(false) }
    var personMenu by remember { mutableStateOf<BpPerson?>(null) }
    var days by remember { mutableStateOf<List<DailyMetric>>(emptyList()) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { importLabBookOnce(ctx, vm, store) }
        refresh++
        days = withContext(Dispatchers.IO) {
            runCatching { vm.repo.daysMerged(vm.activeStrapId) }.getOrDefault(emptyList())
        }
    }
    LaunchedEffect(refresh, personId, compareId) {
        val loaded = withContext(Dispatchers.IO) {
            Triple(store.people(), store.readings(personId), compareId?.let { store.readings(it) } ?: emptyList())
        }
        people = loaded.first
        all = loaded.second
        compareAll = loaded.third
        if (people.isNotEmpty() && people.none { it.id == personId }) personId = BloodPressureStore.SELF_ID
        if (compareId != null && (compareId == personId || people.none { it.id == compareId })) compareId = null
    }

    val person = people.firstOrNull { it.id == personId }
    val nowTs = System.currentTimeMillis() / 1000
    val today = LocalDate.now(zone)
    val fromTs = today.minusDays(range.days - 1L).atStartOfDay(zone).toEpochSecond()
    val prevFromTs = today.minusDays(2L * range.days - 1L).atStartOfDay(zone).toEpochSecond()
    val inRange = remember(all, range) { all.filter { it.takenAt >= fromTs } }
    val prevRange = remember(all, range) { all.filter { it.takenAt in prevFromTs until fromTs } }
    val rolling = remember(all, range) {
        BloodPressureStats.rollingMeans(all, zone).filter { !it.date.isBefore(today.minusDays(range.days - 1L)) }
    }
    val compareRolling = remember(compareAll, range) {
        BloodPressureStats.rollingMeans(compareAll, zone).filter { !it.date.isBefore(today.minusDays(range.days - 1L)) }
    }

    // Photo capture / pick, then the AI read, then a prefilled sheet the user confirms.
    val captureFile = remember { File(File(ctx.cacheDir, "bp_photos").apply { mkdirs() }, "capture.jpg") }
    val captureUri = remember { FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", captureFile) }
    fun readPhoto(uri: Uri) {
        photoBusy = true
        scope.launch {
            try {
                val res = BpPhotoReader.read(ctx, uri)
                editor = BpEditor(prefill = res, source = BpSource.PHOTO, takenAt = resolveDisplayTime(res.time, zone))
            } catch (e: Exception) {
                message = "Couldn't read the photo" to (e.message ?: "Something went wrong reading the photo.")
            } finally {
                photoBusy = false
                runCatching { captureFile.delete() }
            }
        }
    }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) readPhoto(captureUri)
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) readPhoto(uri)
    }
    val importCsv = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val added = withContext(Dispatchers.IO) {
                runCatching {
                    val text = ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                    store.insertAllSkippingDuplicates(BloodPressureExport.parseCsv(text, personId, zone))
                }.getOrNull()
            }
            message = "Import" to (if (added == null) "That file couldn't be read as a blood pressure CSV."
                else "Added $added reading${if (added == 1) "" else "s"} for ${person?.name ?: "this person"}.")
            refresh++
        }
    }
    fun startPhoto() {
        when {
            !BpPhotoReader.isConfigured(ctx) -> message = "Photo reading needs Coach" to
                ("Reading a photo uses the AI provider you set up for Coach (your own key). Set Coach up first, " +
                    "or add the reading by hand.")
            !photoConsent -> showConsent = true
            else -> showPhotoChoice = true
        }
    }

    ScreenScaffold(title = "Blood pressure") {
        HubTabs(Destination.BloodPressure, HubTabSets.health)
        PersonPicker(
            people = people,
            selected = personId,
            onSelect = { personId = it },
            onLongPress = { if (!it.isSelf) personMenu = it },
            onAdd = { showAddPerson = true },
        )

        LatestCard(latest = all.lastOrNull(), zone = zone, showCategories = showCategories, personName = person?.name)

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            NoopButton(
                text = "Add reading", leadingIcon = Icons.Filled.Add, kind = NoopButtonKind.Primary,
                fullWidth = true, modifier = Modifier.weight(1f),
            ) { editor = BpEditor() }
            NoopButton(
                text = if (photoBusy) "Reading…" else "From photo", leadingIcon = Icons.Filled.CameraAlt,
                kind = NoopButtonKind.Secondary, enabled = !photoBusy, fullWidth = true, modifier = Modifier.weight(1f),
            ) { startPhoto() }
        }
        if (photoBusy) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Palette.accent)
                Text("Reading the monitor's display…", style = NoopType.caption, color = Palette.textSecondary)
            }
        }

        SegmentedPillControl(
            items = BpRange.entries.toList(),
            selection = range,
            label = { it.label },
            onSelect = { range = it },
            adaptsToAvailableWidth = true,
        )

        NoopCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CardTitle("Trend", trailing = "${inRange.size} reading${if (inRange.size == 1) "" else "s"}")
                if (inRange.isEmpty()) {
                    EmptyNote("No readings in this period yet.")
                } else {
                    BpTrendChart(
                        readings = inRange, rolling = rolling, compare = compareRolling,
                        fromTs = fromTs, toTs = maxOf(nowTs, fromTs + 3600), zone = zone,
                        showBands = showCategories,
                        modifier = Modifier.fillMaxWidth().height(210.dp),
                    )
                    AxisDates(fromTs, nowTs, zone)
                    Legend(
                        buildList {
                            add(sysColor to "Systolic")
                            add(diaColor to "Diastolic")
                            if (compareId != null) add(compareColor to (people.firstOrNull { it.id == compareId }?.name ?: "Compare"))
                        },
                    )
                    Text("Dots are single readings; the traced lines are the 7-day rolling average.",
                        style = NoopType.footnote, color = Palette.textTertiary)
                }
                if (people.size > 1) {
                    ComparePicker(people.filter { it.id != personId }, compareId) { compareId = it }
                }
            }
        }

        AveragesCard(inRange, prevRange, range, showCategories)

        if (inRange.any { it.pulse != null }) {
            NoopCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val pulses = inRange.mapNotNull { it.pulse }
                    CardTitle("Pulse", trailing = "avg ${pulses.average().roundToInt()} bpm")
                    BpPulseChart(inRange, rolling, fromTs, maxOf(nowTs, fromTs + 3600), zone,
                        Modifier.fillMaxWidth().height(110.dp))
                }
            }
        }

        if (inRange.isNotEmpty()) {
            MorningEveningCard(inRange, zone)
            TimeOfDayCard(inRange, zone)
        }

        if (person?.isSelf == true) LinkedDataCard(all, days, zone)

        HistoryCard(inRange.asReversed(), zone) { editor = BpEditor(existing = it, source = it.source, takenAt = it.takenAt) }

        NoopCard {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CardTitle("Share & settings")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    NoopButton("PDF report", leadingIcon = Icons.Filled.FileDownload, kind = NoopButtonKind.Secondary,
                        fullWidth = true, enabled = person != null && inRange.isNotEmpty(), modifier = Modifier.weight(1f)) {
                        person?.let { BloodPressureExport.sharePdf(ctx, it, inRange, range.label, zone, showCategories) }
                    }
                    NoopButton("CSV", leadingIcon = Icons.Filled.FileDownload, kind = NoopButtonKind.Secondary,
                        fullWidth = true, enabled = person != null && all.isNotEmpty(), modifier = Modifier.weight(1f)) {
                        person?.let { BloodPressureExport.shareCsv(ctx, it, all, zone) }
                    }
                }
                NoopButton("Import CSV for ${person?.name ?: "this person"}", leadingIcon = Icons.Filled.FileUpload,
                    kind = NoopButtonKind.Tertiary, fullWidth = true) {
                    importCsv.launch(arrayOf("text/*", "application/csv", "application/vnd.ms-excel"))
                }
                SettingSwitch(
                    title = "Show guideline categories",
                    detail = "Labels like Normal or Stage 1 from the 2017 ACC/AHA guideline. A guide, not a diagnosis.",
                    checked = showCategories,
                ) { showCategories = it; BpPrefs.setShowCategories(ctx, it) }
                SettingSwitch(
                    title = "Read photos with Coach AI",
                    detail = "Photos of the monitor are sent to ${BpPhotoReader.providerName(ctx)} with your key, " +
                        "read, then discarded. Nothing is saved until you confirm the numbers.",
                    checked = photoConsent,
                ) { photoConsent = it; BpPrefs.setPhotoConsent(ctx, it) }
                Text("Readings stay on this phone and are included in your .noopbak backups. CSV is handy for sharing.",
                    style = NoopType.footnote, color = Palette.textTertiary)
            }
        }
        Spacer(Modifier.height(12.dp))
    }

    editor?.let { e ->
        BpEntrySheet(
            editor = e,
            personName = person?.name ?: "Me",
            zone = zone,
            onDismiss = { editor = null },
            onSave = { reading ->
                scope.launch {
                    withContext(Dispatchers.IO) { store.upsert(reading.copy(personId = e.existing?.personId ?: personId)) }
                    editor = null
                    refresh++
                }
            },
            onDelete = e.existing?.let { ex ->
                {
                    scope.launch {
                        withContext(Dispatchers.IO) { store.delete(ex.id) }
                        editor = null
                        refresh++
                    }
                }
            },
        )
    }

    if (showConsent) {
        AlertDialog(
            onDismissRequest = { showConsent = false },
            title = { Text("Read photos with Coach AI?") },
            text = {
                Text("To read the numbers, the photo is sent to ${BpPhotoReader.providerName(ctx)} using the key " +
                    "you set up for Coach. Only the photo is sent: no name, no other health data. You always " +
                    "check the numbers before anything is saved. You can turn this off in Share & settings.")
            },
            confirmButton = {
                TextButton(onClick = {
                    photoConsent = true; BpPrefs.setPhotoConsent(ctx, true); showConsent = false; showPhotoChoice = true
                }) { Text("Allow") }
            },
            dismissButton = { TextButton(onClick = { showConsent = false }) { Text("Not now") } },
        )
    }

    if (showPhotoChoice) {
        AlertDialog(
            onDismissRequest = { showPhotoChoice = false },
            title = { Text("Photo of the monitor") },
            text = { Text("Fill the frame with the display and avoid glare for the best read.") },
            confirmButton = {
                TextButton(onClick = { showPhotoChoice = false; takePicture.launch(captureUri) }) {
                    Icon(Icons.Filled.CameraAlt, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("Camera")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showPhotoChoice = false
                    pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) {
                    Icon(Icons.Filled.PhotoLibrary, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("Gallery")
                }
            },
        )
    }

    message?.let { (title, body) ->
        val offerManual = title.startsWith("Couldn't") || title.startsWith("Photo reading")
        AlertDialog(
            onDismissRequest = { message = null },
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = { TextButton(onClick = { message = null }) { Text("OK") } },
            dismissButton = if (offerManual) {
                { TextButton(onClick = { message = null; editor = BpEditor() }) { Text("Enter by hand") } }
            } else {
                null
            },
        )
    }

    if (showAddPerson) {
        NameDialog(title = "Add family member", initial = "", confirm = "Add", onDismiss = { showAddPerson = false }) { name ->
            scope.launch {
                val added = withContext(Dispatchers.IO) { store.addPerson(name) }
                showAddPerson = false
                personId = added.id
                refresh++
            }
        }
    }

    personMenu?.let { p ->
        var renaming by remember(p.id) { mutableStateOf(false) }
        var confirmDelete by remember(p.id) { mutableStateOf(false) }
        when {
            renaming -> NameDialog(title = "Rename", initial = p.name, confirm = "Save", onDismiss = { personMenu = null }) { name ->
                scope.launch { withContext(Dispatchers.IO) { store.renamePerson(p.id, name) }; personMenu = null; refresh++ }
            }
            confirmDelete -> AlertDialog(
                onDismissRequest = { personMenu = null },
                title = { Text("Delete ${p.name}?") },
                text = { Text("This permanently deletes ${p.name} and all of their readings from this phone. It can't be undone.") },
                confirmButton = {
                    TextButton(onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { store.deletePerson(p.id) }
                            if (personId == p.id) personId = BloodPressureStore.SELF_ID
                            personMenu = null; refresh++
                        }
                    }) { Text("Delete", color = Palette.statusCritical) }
                },
                dismissButton = { TextButton(onClick = { personMenu = null }) { Text("Cancel") } },
            )
            else -> AlertDialog(
                onDismissRequest = { personMenu = null },
                title = { Text(p.name) },
                confirmButton = { TextButton(onClick = { renaming = true }) { Text("Rename") } },
                dismissButton = { TextButton(onClick = { confirmDelete = true }) { Text("Delete", color = Palette.statusCritical) } },
            )
        }
    }
}

/** The display's clock as today's time (or yesterday's if that would be in the future); else now. */
private fun resolveDisplayTime(hhmm: String?, zone: ZoneId): Long {
    val now = ZonedDateTime.now(zone)
    if (hhmm == null) return now.toEpochSecond()
    val t = runCatching { LocalTime.parse(hhmm) }.getOrNull() ?: return now.toEpochSecond()
    var at = now.toLocalDate().atTime(t).atZone(zone)
    if (at.isAfter(now.plusMinutes(5))) at = at.minusDays(1)
    return at.toEpochSecond()
}
// MARK: - pieces

@Composable
private fun CardTitle(title: String, trailing: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(title.uppercase(Locale.getDefault()), style = NoopType.overline, color = Palette.textSecondary,
            modifier = Modifier.weight(1f))
        if (trailing != null) Text(trailing, style = NoopType.caption, color = Palette.textTertiary)
    }
}

@Composable
private fun EmptyNote(text: String) {
    Text(text, style = NoopType.body, color = Palette.textSecondary, modifier = Modifier.padding(vertical = 18.dp))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PersonPicker(
    people: List<BpPerson>,
    selected: String,
    onSelect: (String) -> Unit,
    onLongPress: (BpPerson) -> Unit,
    onAdd: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    ) {
        for (p in people) {
            val on = p.id == selected
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (on) Palette.textPrimary else Palette.surfaceRaised)
                    .border(1.dp, if (on) Color.Transparent else Palette.hairline, RoundedCornerShape(50))
                    .combinedClickable(onClick = { onSelect(p.id) }, onLongClick = { onLongPress(p) })
                    .padding(horizontal = 16.dp, vertical = 9.dp)
                    .semantics { contentDescription = "${p.name}${if (on) ", selected" else ""}" },
            ) {
                Text(p.name, style = NoopType.caption.copy(fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp),
                    color = if (on) Palette.surfaceBase else Palette.textPrimary)
            }
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .border(1.dp, Palette.hairlineStrong, RoundedCornerShape(50))
                .clickable(onClick = onAdd)
                .padding(horizontal = 14.dp, vertical = 9.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Add, contentDescription = null, tint = Palette.textSecondary, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("Family", style = NoopType.caption, color = Palette.textSecondary)
            }
        }
    }
    if (people.size > 1) {
        Text("Hold a name to rename or delete.", style = NoopType.footnote, color = Palette.textTertiary)
    }
}

@Composable
private fun LatestCard(latest: BpReading?, zone: ZoneId, showCategories: Boolean, personName: String?) {
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CardTitle("Latest", trailing = latest?.let { relativeTime(it.takenAt, zone) })
            if (latest == null) {
                EmptyNote("No readings for ${personName ?: "this person"} yet. Add one by hand or from a photo of the monitor.")
            } else {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("${latest.systolic}", style = NoopType.number(60f), color = Palette.textPrimary)
                    Text("/", style = NoopType.number(44f), color = Palette.textTertiary, modifier = Modifier.padding(horizontal = 2.dp))
                    Text("${latest.diastolic}", style = NoopType.number(60f), color = Palette.textPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("mmHg", style = NoopType.caption, color = Palette.textSecondary, modifier = Modifier.padding(bottom = 12.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (latest.pulse != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Favorite, contentDescription = null, tint = sysColor, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("${latest.pulse} bpm", style = NoopType.body, color = Palette.textSecondary)
                        }
                    }
                    if (showCategories) CategoryChip(latest.systolic.toDouble(), latest.diastolic.toDouble())
                    val extra = listOfNotNull(latest.arm, latest.position).joinToString(" · ")
                    if (extra.isNotEmpty()) Text(extra, style = NoopType.caption, color = Palette.textTertiary)
                }
            }
        }
    }
}

@Composable
private fun CategoryChip(sys: Double, dia: Double) {
    val cat = BloodPressureStats.category(sys, dia)
    val color = when (cat) {
        BloodPressureStats.Category.NORMAL -> Palette.statusPositive
        BloodPressureStats.Category.ELEVATED -> Palette.signalYellow
        BloodPressureStats.Category.STAGE_1 -> Palette.statusWarning
        else -> Palette.statusCritical
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(cat.label.uppercase(Locale.getDefault()), style = NoopType.overline, color = Palette.textSecondary)
    }
}

@Composable
private fun AveragesCard(cur: List<BpReading>, prev: List<BpReading>, range: BpRange, showCategories: Boolean) {
    val s = BloodPressureStats.summarize(cur) ?: return
    val p = BloodPressureStats.summarize(prev)
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CardTitle("Average", trailing = "${s.count} reading${if (s.count == 1) "" else "s"}")
            Row(verticalAlignment = Alignment.Bottom) {
                Text("${s.systolic.roundToInt()}/${s.diastolic.roundToInt()}", style = NoopType.number(40f), color = Palette.textPrimary)
                Spacer(Modifier.width(6.dp))
                Text("mmHg", style = NoopType.caption, color = Palette.textSecondary, modifier = Modifier.padding(bottom = 8.dp))
                Spacer(Modifier.weight(1f))
                s.pulse?.let {
                    Text("${it.roundToInt()} bpm", style = NoopType.body, color = Palette.textSecondary, modifier = Modifier.padding(bottom = 8.dp))
                }
            }
            if (p != null) {
                val ds = (s.systolic - p.systolic).roundToInt()
                val dd = (s.diastolic - p.diastolic).roundToInt()
                fun arrow(d: Int) = when { d > 0 -> "↑ $d"; d < 0 -> "↓ ${-d}"; else -> "→ 0" }
                Text("${arrow(ds)} / ${arrow(dd)} mmHg ${range.vs}", style = NoopType.caption, color = Palette.textSecondary)
            } else {
                Text("No readings in the period before to compare with.", style = NoopType.caption, color = Palette.textTertiary)
            }
            if (showCategories) CategoryChip(s.systolic, s.diastolic)
        }
    }
}

@Composable
private fun MorningEveningCard(readings: List<BpReading>, zone: ZoneId) {
    val (am, pm) = BloodPressureStats.morningEvening(readings, zone)
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CardTitle("Morning vs evening")
            Row(Modifier.fillMaxWidth()) {
                for ((label, s) in listOf("Morning · 4–12" to am, "Evening · 17–24" to pm)) {
                    Column(Modifier.weight(1f)) {
                        Text(label, style = NoopType.caption, color = Palette.textSecondary)
                        if (s == null) {
                            Text("—", style = NoopType.number(30f), color = Palette.textTertiary)
                            Text("no readings", style = NoopType.footnote, color = Palette.textTertiary)
                        } else {
                            Text("${s.systolic.roundToInt()}/${s.diastolic.roundToInt()}", style = NoopType.number(30f), color = Palette.textPrimary)
                            Text("${s.count} reading${if (s.count == 1) "" else "s"}", style = NoopType.footnote, color = Palette.textTertiary)
                        }
                    }
                }
            }
            if (am != null && pm != null) {
                val d = (am.systolic - pm.systolic).roundToInt()
                Text(
                    when {
                        abs(d) < 3 -> "Mornings and evenings are about the same."
                        d > 0 -> "Mornings run $d mmHg higher (systolic) than evenings."
                        else -> "Evenings run ${-d} mmHg higher (systolic) than mornings."
                    },
                    style = NoopType.caption, color = Palette.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun TimeOfDayCard(readings: List<BpReading>, zone: ZoneId) {
    val blocks = BloodPressureStats.hourBlocks(readings, zone)
    val present = blocks.filterNotNull()
    if (present.isEmpty()) return
    val lo = present.min(); val hi = present.max()
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CardTitle("Time of day", trailing = "systolic")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                blocks.forEachIndexed { i, v ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        val frac = if (v == null || hi <= lo) 0.35f else (0.18f + 0.72f * ((v - lo) / (hi - lo)).toFloat())
                        Box(
                            Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(10.dp))
                                .background(if (v == null) Palette.surfaceInset else sysColor.copy(alpha = frac)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(v?.roundToInt()?.toString() ?: "—", style = NoopType.caption.copy(fontWeight = FontWeight.Medium),
                                color = if (v == null) Palette.textTertiary else Palette.textPrimary)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("%02d".format(i * 4), style = NoopType.footnote, color = Palette.textTertiary)
                    }
                }
            }
            Text("Average systolic in 4-hour blocks. Darker means higher.", style = NoopType.footnote, color = Palette.textTertiary)
        }
    }
}

private data class BpLink(val label: String, val unit: String, val r: Double?, val n: Int)

@Composable
private fun LinkedDataCard(all: List<BpReading>, days: List<DailyMetric>, zone: ZoneId) {
    val rows = remember(all, days) {
        val bp = BloodPressureStats.dailyMeans(all, zone).associateBy { it.date.toString() }
        val byDay = days.associateBy { it.day }
        fun link(label: String, unit: String, sel: (DailyMetric) -> Double?): BpLink {
            val pairs = bp.mapNotNull { (day, m) -> byDay[day]?.let(sel)?.let { m.systolic to it } }
            return BpLink(label, unit, BloodPressureStats.pearson(pairs.map { it.second }, pairs.map { it.first }), pairs.size)
        }
        listOf(
            link("Resting HR", "resting HR") { it.restingHr?.toDouble() },
            link("HRV", "HRV") { it.avgHrv },
            link("Sleep", "sleep") { it.totalSleepMin?.div(60.0) },
            link("Effort", "Effort") { it.strain },
        )
    }
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CardTitle("Alongside your data")
            if (rows.all { it.r == null }) {
                Text("Once you have readings on 8 or more days that also have strap data, this shows whether your " +
                    "blood pressure moves with resting HR, HRV, sleep and Effort.",
                    style = NoopType.caption, color = Palette.textSecondary)
            }
            for (row in rows) {
                val r = row.r
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text(row.label, style = NoopType.body, color = Palette.textPrimary)
                        Text(
                            when {
                                r == null -> "Not enough paired days yet (${row.n} of 8)"
                                abs(r) < 0.2 -> "No clear pattern over ${row.n} days"
                                else -> "Systolic tends to be higher when ${row.unit} is ${if (r > 0) "higher" else "lower"} · ${row.n} days"
                            },
                            style = NoopType.footnote, color = Palette.textTertiary,
                        )
                    }
                    if (r != null) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text("r %.2f".format(r), style = NoopType.caption.copy(fontWeight = FontWeight.Medium), color = Palette.textSecondary)
                            Text(BloodPressureStats.strength(r), style = NoopType.footnote, color = Palette.textTertiary)
                        }
                    }
                }
            }
            Text("A pattern, not proof of cause. Ask Coach to dig into it.", style = NoopType.footnote, color = Palette.textTertiary)
        }
    }
}

@Composable
private fun HistoryCard(newestFirst: List<BpReading>, zone: ZoneId, onOpen: (BpReading) -> Unit) {
    if (newestFirst.isEmpty()) return
    val dayFmt = remember { DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()) }
    val timeFmt = remember { DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault()) }
    var expanded by remember { mutableStateOf(false) }
    val shown = if (expanded) newestFirst else newestFirst.take(12)
    NoopCard {
        Column {
            CardTitle("History")
            Spacer(Modifier.height(6.dp))
            var lastDay: LocalDate? = null
            for (item in shown) {
                val t = Instant.ofEpochSecond(item.takenAt).atZone(zone)
                if (t.toLocalDate() != lastDay) {
                    lastDay = t.toLocalDate()
                    Text(dayFmt.format(t), style = NoopType.caption, color = Palette.textTertiary,
                        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onOpen(item) }
                        .padding(vertical = 8.dp),
                ) {
                    Text(timeFmt.format(t), style = NoopType.caption, color = Palette.textSecondary, modifier = Modifier.width(52.dp))
                    Text("${item.systolic}/${item.diastolic}", style = NoopType.number(20f), color = Palette.textPrimary)
                    Spacer(Modifier.width(10.dp))
                    Text(item.pulse?.let { "$it bpm" } ?: "", style = NoopType.caption, color = Palette.textTertiary)
                    Spacer(Modifier.weight(1f))
                    if (item.source == BpSource.PHOTO) {
                        Icon(Icons.Filled.CameraAlt, contentDescription = "From photo", tint = Palette.textTertiary,
                            modifier = Modifier.size(14.dp))
                    }
                    Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = Palette.textTertiary, modifier = Modifier.size(18.dp))
                }
            }
            if (newestFirst.size > 12) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Show less" else "Show all ${newestFirst.size}", color = Palette.accent)
                }
            }
        }
    }
}

@Composable
private fun ComparePicker(others: List<BpPerson>, selected: String?, onSelect: (String?) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        Text("Compare", style = NoopType.caption, color = Palette.textTertiary)
        for (p in listOf<BpPerson?>(null) + others) {
            val on = p?.id == selected
            Box(
                Modifier.clip(RoundedCornerShape(50))
                    .background(if (on) Palette.surfaceOverlay else Color.Transparent)
                    .border(1.dp, if (on) compareColor else Palette.hairline, RoundedCornerShape(50))
                    .clickable { onSelect(p?.id) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) { Text(p?.name ?: "None", style = NoopType.caption, color = Palette.textPrimary) }
        }
    }
}

@Composable
private fun Legend(items: List<Pair<Color, String>>) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        for ((c, l) in items) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(c))
                Spacer(Modifier.width(5.dp))
                Text(l, style = NoopType.caption, color = Palette.textSecondary)
            }
        }
    }
}

@Composable
private fun AxisDates(fromTs: Long, toTs: Long, zone: ZoneId) {
    val fmt = remember { DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()) }
    val mid = (fromTs + toTs) / 2
    Row(Modifier.fillMaxWidth().padding(start = 30.dp)) {
        for ((i, ts) in listOf(fromTs, mid, toTs).withIndex()) {
            Text(fmt.format(Instant.ofEpochSecond(ts).atZone(zone)), style = NoopType.footnote, color = Palette.textTertiary,
                textAlign = when (i) { 0 -> TextAlign.Start; 1 -> TextAlign.Center; else -> TextAlign.End },
                modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun SettingSwitch(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = NoopType.body, color = Palette.textPrimary)
            Text(detail, style = NoopType.footnote, color = Palette.textTertiary)
        }
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Palette.surfaceBase, checkedTrackColor = Palette.accent),
        )
    }
}

@Composable
private fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.surfaceOverlay)
                    .border(1.dp, Palette.hairline, RoundedCornerShape(14.dp)).padding(14.dp),
            ) {
                if (name.isEmpty()) Text("Name, e.g. Mum", style = NoopType.body, color = Palette.textTertiary)
                BasicTextField(
                    value = name, onValueChange = { name = it.take(40) }, singleLine = true,
                    textStyle = NoopType.body.copy(color = Palette.textPrimary), cursorBrush = SolidColor(Palette.accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onConfirm(name) }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun relativeTime(ts: Long, zone: ZoneId): String {
    val t = Instant.ofEpochSecond(ts).atZone(zone)
    val today = LocalDate.now(zone)
    val time = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault()).format(t)
    return when (t.toLocalDate()) {
        today -> "Today $time"
        today.minusDays(1) -> "Yesterday $time"
        else -> DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.getDefault()).format(t)
    }
}
// MARK: - entry sheet

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BpEntrySheet(
    editor: BpEditor,
    personName: String,
    zone: ZoneId,
    onDismiss: () -> Unit,
    onSave: (BpReading) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val ctx = LocalContext.current
    val ex = editor.existing
    var sys by remember { mutableStateOf(ex?.systolic?.toString() ?: editor.prefill?.systolic?.toString() ?: "") }
    var dia by remember { mutableStateOf(ex?.diastolic?.toString() ?: editor.prefill?.diastolic?.toString() ?: "") }
    var pul by remember { mutableStateOf(ex?.pulse?.toString() ?: editor.prefill?.pulse?.toString() ?: "") }
    var takenAt by remember { mutableStateOf(ex?.takenAt ?: editor.takenAt) }
    var arm by remember { mutableStateOf(ex?.arm ?: "") }
    var position by remember { mutableStateOf(ex?.position ?: "") }
    var note by remember { mutableStateOf(ex?.note ?: "") }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = Palette.surfaceRaised) {
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(bottom = 28.dp),
        ) {
            Text(if (ex != null) "Edit reading" else "New reading · $personName", style = NoopType.title2, color = Palette.textPrimary)
            if (editor.source == BpSource.PHOTO && ex == null) {
                Text("Read from your photo. Check every number against the monitor before saving.",
                    style = NoopType.caption, color = Palette.statusWarning)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BpNumberField("Systolic", sys, { sys = it; error = null }, "mmHg", Modifier.weight(1f))
                BpNumberField("Diastolic", dia, { dia = it; error = null }, "mmHg", Modifier.weight(1f))
                BpNumberField("Pulse", pul, { pul = it; error = null }, "bpm", Modifier.weight(1f))
            }
            val t = Instant.ofEpochSecond(takenAt).atZone(zone)
            Column {
                Text("TAKEN", style = NoopType.overline, color = Palette.textSecondary)
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.surfaceOverlay)
                        .border(1.dp, Palette.hairline, RoundedCornerShape(14.dp))
                        .clickable {
                            val dlg = DatePickerDialog(ctx, { _, y, m, d ->
                                TimePickerDialog(ctx, { _, hh, mm ->
                                    takenAt = LocalDate.of(y, m + 1, d).atTime(hh, mm).atZone(zone).toEpochSecond()
                                }, t.hour, t.minute, true).show()
                            }, t.year, t.monthValue - 1, t.dayOfMonth)
                            dlg.datePicker.maxDate = System.currentTimeMillis()
                            dlg.show()
                        }
                        .padding(14.dp),
                ) {
                    Text(DateTimeFormatter.ofPattern("EEE d MMM yyyy · HH:mm", Locale.getDefault()).format(t),
                        style = NoopType.body, color = Palette.textPrimary)
                }
            }
            Text("ARM", style = NoopType.overline, color = Palette.textSecondary)
            SegmentedPillControl(items = listOf("", "Left", "Right"), selection = arm, label = { it.ifEmpty { "—" } },
                onSelect = { arm = it }, adaptsToAvailableWidth = true)
            Text("POSITION", style = NoopType.overline, color = Palette.textSecondary)
            SegmentedPillControl(items = listOf("", "Sitting", "Standing", "Lying"), selection = position,
                label = { it.ifEmpty { "—" } }, onSelect = { position = it }, adaptsToAvailableWidth = true)
            Column {
                Text("NOTE", style = NoopType.overline, color = Palette.textSecondary)
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.surfaceOverlay)
                        .border(1.dp, Palette.hairline, RoundedCornerShape(14.dp)).padding(14.dp),
                ) {
                    if (note.isEmpty()) Text("Optional, e.g. after coffee", style = NoopType.body, color = Palette.textTertiary)
                    BasicTextField(value = note, onValueChange = { note = it.take(200) },
                        textStyle = NoopType.body.copy(color = Palette.textPrimary), cursorBrush = SolidColor(Palette.accent),
                        modifier = Modifier.fillMaxWidth())
                }
            }
            error?.let { Text(it, style = NoopType.caption, color = Palette.statusCritical) }
            NoopButton(text = "Save", kind = NoopButtonKind.Primary, fullWidth = true) {
                val s = sys.toIntOrNull(); val d = dia.toIntOrNull(); val p = pul.toIntOrNull()
                val problem = BpValidation.problem(s, d, p)
                if (problem != null) {
                    error = problem
                } else {
                    onSave(
                        BpReading(
                            id = ex?.id ?: java.util.UUID.randomUUID().toString(),
                            personId = ex?.personId ?: "",
                            takenAt = takenAt, systolic = s!!, diastolic = d!!, pulse = p,
                            arm = arm.ifEmpty { null }, position = position.ifEmpty { null },
                            note = note.trim().ifEmpty { null },
                            source = ex?.source ?: editor.source,
                        ),
                    )
                }
            }
            if (onDelete != null) {
                NoopButton(text = "Delete reading", kind = NoopButtonKind.Tertiary, fullWidth = true) { confirmDelete = true }
            }
        }
    }
    if (confirmDelete && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this reading?") },
            text = { Text("It will be removed permanently.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Delete", color = Palette.statusCritical) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun BpNumberField(label: String, value: String, onChange: (String) -> Unit, unit: String, modifier: Modifier) {
    Column(modifier) {
        Text(label.uppercase(Locale.getDefault()), style = NoopType.overline, color = Palette.textSecondary)
        Spacer(Modifier.height(4.dp))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.surfaceOverlay)
                .border(1.dp, Palette.hairline, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            BasicTextField(
                value = value,
                onValueChange = { v -> onChange(v.filter { it.isDigit() }.take(3)) },
                singleLine = true,
                textStyle = NoopType.number(28f).copy(color = Palette.textPrimary),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                cursorBrush = SolidColor(Palette.accent),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "$label, $unit" },
            )
            Text(unit, style = NoopType.footnote, color = Palette.textTertiary)
        }
    }
}

// MARK: - charts

private fun DrawScope.dottedHLine(y: Float, x0: Float, x1: Float, color: Color) {
    val step = 5.dp.toPx()
    val radius = 0.8.dp.toPx()
    var x = x0
    while (x <= x1) { drawCircle(color, radius, Offset(x, y)); x += step }
}

private fun DrawScope.axisLabel(text: String, x: Float, y: Float, color: Color) {
    val paint = android.graphics.Paint().apply {
        this.color = color.toArgb(); textSize = 9.5.sp.toPx(); isAntiAlias = true
    }
    drawContext.canvas.nativeCanvas.drawText(text, x, y + paint.textSize / 3f, paint)
}

@Composable
private fun BpTrendChart(
    readings: List<BpReading>,
    rolling: List<DayMean>,
    compare: List<DayMean>,
    fromTs: Long,
    toTs: Long,
    zone: ZoneId,
    showBands: Boolean,
    modifier: Modifier,
) {
    val sysC = sysColor; val diaC = diaColor; val cmpC = compareColor
    val grid = Palette.hairlineStrong; val label = Palette.textTertiary
    val stem = Palette.textTertiary.copy(alpha = 0.45f)
    val bandHi = Palette.statusCritical; val bandMid = Palette.statusWarning; val bandLow = Palette.signalYellow
    val summary = "Blood pressure trend, ${readings.size} readings"
    Canvas(modifier.semantics { contentDescription = summary }) {
        val values = readings.flatMap { listOf(it.systolic.toDouble(), it.diastolic.toDouble()) } +
            rolling.flatMap { listOf(it.systolic, it.diastolic) } + compare.flatMap { listOf(it.systolic, it.diastolic) }
        var lo = floor(((values.minOrNull() ?: 70.0) - 8) / 10) * 10
        var hi = ceil(((values.maxOrNull() ?: 140.0) + 8) / 10) * 10
        if (showBands) hi = maxOf(hi, 150.0)
        if (hi - lo < 40) { lo -= 10; hi = lo + 50 }
        val left = 30.dp.toPx(); val right = size.width - 4.dp.toPx()
        val top = 6.dp.toPx(); val bottom = size.height - 6.dp.toPx()
        fun py(v: Double) = (bottom - ((v - lo) / (hi - lo)) * (bottom - top)).toFloat()
        fun px(ts: Long) = left + ((ts - fromTs).toFloat() / (toTs - fromTs).toFloat()).coerceIn(0f, 1f) * (right - left)

        if (showBands) {
            fun band(a: Double, b: Double, c: Color) {
                val y0 = py(minOf(b, hi)); val y1 = py(maxOf(a, lo))
                if (y1 > y0) drawRect(c.copy(alpha = 0.07f), Offset(left, y0), Size(right - left, y1 - y0))
            }
            band(140.0, hi, bandHi); band(130.0, 140.0, bandMid); band(120.0, 130.0, bandLow)
        }
        var g = lo
        while (g <= hi) {
            dottedHLine(py(g), left, right, grid)
            axisLabel(g.toInt().toString(), 0f, py(g), label)
            g += 20
        }
        // Each reading: a faint dotted stem from diastolic up to systolic, capped with the two values.
        val dotR = 2.6.dp.toPx()
        for (item in readings) {
            val x = px(item.takenAt)
            val ys = py(item.systolic.toDouble()); val yd = py(item.diastolic.toDouble())
            var yy = ys
            while (yy < yd) { drawCircle(stem, 0.8.dp.toPx(), Offset(x, yy)); yy += 3.dp.toPx() }
            drawCircle(sysC, dotR, Offset(x, ys))
            drawCircle(diaC, dotR, Offset(x, yd))
        }
        fun noon(d: LocalDate) = d.atTime(12, 0).atZone(zone).toEpochSecond()
        with(DotMatrix) {
            if (rolling.size >= 2) {
                dotTrace(rolling.map { Offset(px(noon(it.date)), py(it.systolic)) }, sysC.copy(alpha = 0.75f))
                dotTrace(rolling.map { Offset(px(noon(it.date)), py(it.diastolic)) }, diaC.copy(alpha = 0.75f))
            }
            if (compare.size >= 2) {
                dotTrace(compare.map { Offset(px(noon(it.date)), py(it.systolic)) }, cmpC)
                dotTrace(compare.map { Offset(px(noon(it.date)), py(it.diastolic)) }, cmpC.copy(alpha = 0.6f))
            }
        }
    }
}

@Composable
private fun BpPulseChart(readings: List<BpReading>, rolling: List<DayMean>, fromTs: Long, toTs: Long, zone: ZoneId, modifier: Modifier) {
    val c = Palette.accent; val grid = Palette.hairlineStrong; val label = Palette.textTertiary
    Canvas(modifier.semantics { contentDescription = "Pulse trend" }) {
        val vals = readings.mapNotNull { it.pulse?.toDouble() }
        if (vals.isEmpty()) return@Canvas
        val lo = floor((vals.min() - 6) / 10) * 10
        val hi = maxOf(ceil((vals.max() + 6) / 10) * 10, lo + 20)
        val left = 30.dp.toPx(); val right = size.width - 4.dp.toPx()
        val top = 4.dp.toPx(); val bottom = size.height - 4.dp.toPx()
        fun py(v: Double) = (bottom - ((v - lo) / (hi - lo)) * (bottom - top)).toFloat()
        fun px(ts: Long) = left + ((ts - fromTs).toFloat() / (toTs - fromTs).toFloat()).coerceIn(0f, 1f) * (right - left)
        for (g in listOf(lo, hi)) { dottedHLine(py(g), left, right, grid); axisLabel(g.toInt().toString(), 0f, py(g), label) }
        for (item in readings) item.pulse?.let { drawCircle(c, 2.4.dp.toPx(), Offset(px(item.takenAt), py(it.toDouble()))) }
        val pts = rolling.mapNotNull { m -> m.pulse?.let { Offset(px(m.date.atTime(12, 0).atZone(zone).toEpochSecond()), py(it)) } }
        if (pts.size >= 2) with(DotMatrix) { dotTrace(pts, c.copy(alpha = 0.6f)) }
    }
}

/** Compact Today card: the wearer's latest reading and 7-day average. Hidden until there is a reading. */
@Composable
internal fun BloodPressureTodayCard(onOpen: () -> Unit) {
    val ctx = LocalContext.current
    var latest by remember { mutableStateOf<BpReading?>(null) }
    var week by remember { mutableStateOf<BloodPressureStats.Summary?>(null) }
    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis() / 1000
            val recent = BloodPressureStore.get(ctx).readings(BloodPressureStore.SELF_ID, now - 90L * 86400)
            recent.lastOrNull() to BloodPressureStats.summarize(recent.filter { it.takenAt >= now - 7L * 86400 })
        }
        latest = loaded.first
        week = loaded.second
    }
    val l = latest ?: return
    val zone = remember { ZoneId.systemDefault() }
    NoopCard(modifier = Modifier.clickable(onClick = onOpen)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("BLOOD PRESSURE", style = NoopType.overline, color = Palette.textSecondary)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("${l.systolic}/${l.diastolic}", style = NoopType.number(32f), color = Palette.textPrimary)
                    Spacer(Modifier.width(6.dp))
                    Text("mmHg", style = NoopType.caption, color = Palette.textSecondary, modifier = Modifier.padding(bottom = 5.dp))
                }
                Text(
                    relativeTime(l.takenAt, zone) +
                        (week?.let { " · 7-day avg ${it.systolic.roundToInt()}/${it.diastolic.roundToInt()}" } ?: ""),
                    style = NoopType.footnote, color = Palette.textTertiary,
                )
            }
            Icon(Icons.Filled.ChevronRight, contentDescription = "Open blood pressure", tint = Palette.textTertiary)
        }
    }
}