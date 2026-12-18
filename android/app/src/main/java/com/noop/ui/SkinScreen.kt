package com.noop.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.noop.data.SkinStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val skinDayFmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())
private val skinShortFmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())

/** The system camera, asked (where it listens) to open on the front lens for a selfie. */
private class TakeSelfie : ActivityResultContracts.TakePicture() {
    override fun createIntent(context: android.content.Context, input: Uri) =
        super.createIntent(context, input).apply {
            putExtra("android.intent.extras.CAMERA_FACING", 1)
            putExtra("android.intent.extras.LENS_FACING_FRONT", 1)
            putExtra("android.intent.extra.USE_FRONT_CAMERA", true)
        }
}

/**
 * Skincare (Boop): a daily selfie and a ten-second check-in, a before/after compare, a photo timeline
 * and a skin-vs-sleep read-out. Photos stay on this phone (private app storage, metadata stripped) and
 * are never sent to the AI.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SkinScreen(vm: AppViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val today = LocalDate.now()
    var day by remember { mutableStateOf(today) }
    var refresh by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var showChoice by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<String?>(null) }
    // Destructive actions always ask first: deleting a selfie, or replacing a day that already has one.
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    var confirmReplace by remember { mutableStateOf<(() -> Unit)?>(null) }

    val photoDays by produceState(emptyList<String>(), refresh) {
        value = withContext(Dispatchers.IO) { runCatching { SkinStore.migrateLegacy(ctx) }; SkinStore.photoDays(ctx) }
    }
    val entries by produceState(emptyMap<String, SkinStore.Entry>(), refresh) { value = withContext(Dispatchers.IO) { SkinStore.entries(ctx) } }
    val entry = entries[day.toString()] ?: SkinStore.Entry(day.toString())
    fun saveEntry(e: SkinStore.Entry) { SkinStore.save(ctx, e); refresh++ }

    val captureFile = remember { File(File(ctx.cacheDir, "skin_capture").apply { mkdirs() }, "selfie.jpg") }
    val captureUri = remember { androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", captureFile) }
    fun store(uri: Uri, fromCamera: Boolean) {
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { SkinStore.savePhoto(ctx, uri, day.toString(), fromCamera) }
                refresh++
            } catch (e: Exception) {
                problem = e.message ?: "Couldn't save that photo."
            } finally {
                busy = false
                runCatching { captureFile.delete() }
            }
        }
    }
    val takeSelfie = rememberLauncherForActivityResult(TakeSelfie()) { ok -> if (ok) store(captureUri, fromCamera = true) }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) store(uri, fromCamera = false) }

    ScreenScaffold(title = "Skin") {
        HubTabs(Destination.Skin, HubTabSets.health)

        // --- Day picker (today and the past week) ---
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
            for (off in 6 downTo 0) {
                val d = today.minusDays(off.toLong())
                val on = d == day
                val has = d.toString() in photoDays
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                        .background(if (on) Palette.textPrimary else Palette.surfaceRaised)
                        .clickable { day = d }
                        .padding(vertical = 8.dp),
                ) {
                    Text(if (off == 0) "TODAY" else d.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Locale.getDefault()).uppercase().take(3),
                        style = NoopType.footnote.copy(fontSize = androidx.compose.ui.unit.TextUnit(9f, androidx.compose.ui.unit.TextUnitType.Sp)),
                        color = if (on) Palette.surfaceBase else Palette.textTertiary)
                    Text("${d.dayOfMonth}", style = NoopType.number(17f), color = if (on) Palette.surfaceBase else Palette.textPrimary)
                    Box(Modifier.padding(top = 3.dp).size(5.dp).clip(CircleShape)
                        .background(if (has) DotMatrix.AURORA[0] else androidx.compose.ui.graphics.Color.Transparent))
                }
            }
        }

        // --- Today's selfie ---
        NoopCard {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (day == today) "Today's selfie" else day.format(skinDayFmt), style = NoopType.headline,
                        color = Palette.textPrimary, modifier = Modifier.weight(1f))
                    val streak = SkinStore.streak(photoDays.toSet(), today)
                    if (streak > 0) Text("$streak-day streak", style = NoopType.footnote, color = DotMatrix.AURORA[0])
                }
                if (day.toString() in photoDays) {
                    SkinPhoto(day.toString(), refresh, Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(RoundedCornerShape(18.dp))
                        .clickable { viewing = day.toString() })
                } else {
                    val last = photoDays.lastOrNull { it < day.toString() }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(RoundedCornerShape(18.dp))
                            .background(Palette.surfaceRaised).border(1.dp, Palette.hairline, RoundedCornerShape(18.dp))
                            .clickable { showChoice = true },
                    ) {
                        // The last selfie, faint, so today's can match its framing.
                        if (last != null) SkinPhoto(last, refresh,
                            Modifier.fillMaxSize().drawWithContent { drawContent(); drawRect(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.72f)) })
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Filled.CameraAlt, contentDescription = null, tint = DotMatrix.AURORA[1], modifier = Modifier.size(36.dp))
                            Text(if (busy) "Saving…" else "Take a selfie", style = NoopType.headline, color = Palette.textPrimary)
                            Text(if (last != null) "Match the framing of your last one" else "Same spot, same light, bare skin",
                                style = NoopType.footnote, color = Palette.textSecondary)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    NoopButton(if (day.toString() in photoDays) "Retake" else "Camera", leadingIcon = Icons.Filled.CameraAlt,
                        kind = NoopButtonKind.Primary, fullWidth = true, enabled = !busy, modifier = Modifier.weight(1f)) {
                        val go = { takeSelfie.launch(captureUri) }
                        if (day.toString() in photoDays) confirmReplace = go else go()
                    }
                    NoopButton("Gallery", leadingIcon = Icons.Filled.PhotoLibrary, kind = NoopButtonKind.Secondary,
                        fullWidth = true, enabled = !busy, modifier = Modifier.weight(1f)) {
                        val go = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                        if (day.toString() in photoDays) confirmReplace = go else go()
                    }
                }
                Text("For a fair comparison: same place, same light (a window is best), no makeup, face straight on.",
                    style = NoopType.footnote, color = Palette.textTertiary)
            }
        }

        // --- Check-in ---
        NoopCard {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("How's your skin?", style = NoopType.headline, color = Palette.textPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf("Rough", "Meh", "Okay", "Good", "Great").forEachIndexed { i, label ->
                        val r = i + 1
                        val on = entry.rating == r
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                                .background(if (on) DotMatrix.AURORA[0].copy(alpha = 0.18f) else Palette.surfaceRaised)
                                .border(1.dp, if (on) DotMatrix.AURORA[0] else Palette.hairline, RoundedCornerShape(14.dp))
                                .clickable(role = Role.Button) { saveEntry(entry.copy(rating = if (on) 0 else r)) }
                                .padding(vertical = 10.dp),
                        ) {
                            Text("$r", style = NoopType.number(20f), color = if (on) DotMatrix.AURORA[0] else Palette.textPrimary)
                            Text(label, style = NoopType.footnote, color = Palette.textTertiary)
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SkinStore.TAGS.forEach { tag ->
                        val on = tag in entry.tags
                        SkinChip(tag, on) { saveEntry(entry.copy(tags = if (on) entry.tags - tag else entry.tags + tag)) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SkinChip("Morning routine done", entry.am) { saveEntry(entry.copy(am = !entry.am)) }
                    SkinChip("Night routine done", entry.pm) { saveEntry(entry.copy(pm = !entry.pm)) }
                }
                var note by remember(day, entries.isNotEmpty()) { mutableStateOf(entry.note) }
                LaunchedEffect(day, note) {
                    if (note == entry.note) return@LaunchedEffect
                    kotlinx.coroutines.delay(600)
                    saveEntry(entry.copy(note = note))
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(500) },
                    label = { Text("Notes: products, new things, how it feels") },
                    minLines = 2, maxLines = 5,
                    textStyle = NoopType.body,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // --- Before / after ---
        if (photoDays.size >= 2) CompareCard(photoDays, refresh)

        // --- Skin vs sleep ---
        val recent by vm.recentDays.collectAsStateWithLifecycle()
        val link = remember(entries, recent) {
            SkinStore.sleepLink(
                entries.mapValues { it.value.rating },
                recent.mapNotNull { d -> d.totalSleepMin?.let { d.day to it } }.toMap(),
            )
        }
        NoopCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Skin and sleep", style = NoopType.headline, color = Palette.textPrimary)
                if (link == null) {
                    Text("Rate your skin most days. Once there are a few nights each side of 7 hours, Boop shows how your " +
                        "rating differs after longer sleep.", style = NoopType.footnote, color = Palette.textSecondary)
                } else {
                    Text(String.format(Locale.getDefault(), "%.1f after 7h+ of sleep  ·  %.1f after shorter nights",
                        link.longMean, link.shortMean), style = NoopType.body, color = Palette.textPrimary)
                    Text("Your average skin rating (1 to 5), from ${link.longN} and ${link.shortN} days. A pattern in your " +
                        "own log, not proof of cause.", style = NoopType.footnote, color = Palette.textTertiary)
                }
            }
        }

        // --- Timeline ---
        if (photoDays.isNotEmpty()) {
            NoopCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row { Text("Timeline", style = NoopType.headline, color = Palette.textPrimary, modifier = Modifier.weight(1f))
                        Text("${photoDays.size} selfie${if (photoDays.size == 1) "" else "s"}", style = NoopType.footnote, color = Palette.textTertiary) }
                    photoDays.asReversed().chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            row.forEach { d ->
                                Column(Modifier.weight(1f).clickable { viewing = d }) {
                                    SkinPhoto(d, refresh, Modifier.fillMaxWidth().aspectRatio(3f / 4f)
                                        .clip(RoundedCornerShape(12.dp)), maxPx = 360)
                                    Text(LocalDate.parse(d).format(skinShortFmt), style = NoopType.footnote, color = Palette.textTertiary,
                                        modifier = Modifier.padding(top = 4.dp))
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }

        SkinReminderCard()

        Text("Selfies stay on this phone in Boop's private storage, with location and camera details removed. " +
            "They're never sent to the AI, and they're included in your backups.",
            style = NoopType.footnote, color = Palette.textTertiary)
        Spacer(Modifier.height(12.dp))
    }

    if (showChoice) {
        AlertDialog(
            onDismissRequest = { showChoice = false },
            title = { Text("Add a selfie") },
            text = { Text("Take one now, or pick one you already have.") },
            confirmButton = { TextButton(onClick = { showChoice = false; takeSelfie.launch(captureUri) }) { Text("Camera") } },
            dismissButton = { TextButton(onClick = {
                showChoice = false; pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }) { Text("Gallery") } },
        )
    }

    viewing?.let { d ->
        AlertDialog(
            onDismissRequest = { viewing = null },
            title = { Text(LocalDate.parse(d).format(skinDayFmt)) },
            text = { SkinPhoto(d, refresh, Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(RoundedCornerShape(16.dp))) },
            confirmButton = { TextButton(onClick = { viewing = null }) { Text("Close") } },
            dismissButton = { TextButton(onClick = { viewing = null; confirmDelete = d }) {
                Text("Delete photo", color = Palette.statusCritical) } },
        )
    }

    confirmDelete?.let { d ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete this selfie?") },
            text = { Text("The photo from ${LocalDate.parse(d).format(skinDayFmt)} will be permanently deleted from this phone. " +
                "This can't be undone, unless it's in a backup. Your check-in for that day is kept.") },
            confirmButton = { TextButton(onClick = { SkinStore.deletePhoto(ctx, d); confirmDelete = null; refresh++ }) {
                Text("Delete", color = Palette.statusCritical) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }

    confirmReplace?.let { go ->
        AlertDialog(
            onDismissRequest = { confirmReplace = null },
            title = { Text("Replace this selfie?") },
            text = { Text("${if (day == today) "Today" else day.format(skinDayFmt)} already has a selfie. A new one " +
                "replaces it, and the old photo can't be recovered.") },
            confirmButton = { TextButton(onClick = { confirmReplace = null; go() }) { Text("Replace") } },
            dismissButton = { TextButton(onClick = { confirmReplace = null }) { Text("Cancel") } },
        )
    }

    problem?.let { msg ->
        AlertDialog(
            onDismissRequest = { problem = null },
            title = { Text("Couldn't add the photo") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { problem = null }) { Text("OK") } },
        )
    }
}

@Composable
private fun SkinChip(label: String, on: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Text(
        label,
        style = NoopType.footnote,
        color = if (on) DotMatrix.AURORA[0] else Palette.textPrimary,
        modifier = Modifier.clip(shape)
            .background(if (on) DotMatrix.AURORA[0].copy(alpha = 0.14f) else Palette.surfaceRaised)
            .border(1.dp, if (on) DotMatrix.AURORA[0] else Palette.hairline, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

/** [day]'s selfie, decrypted in memory and decoded off the main thread at about [maxPx] on the long side. */
@Composable
private fun SkinPhoto(day: String, key: Int, modifier: Modifier, maxPx: Int = 1200) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, day, key) {
        value = withContext(Dispatchers.IO) { SkinStore.readPhoto(ctx, day)?.let { decodeSampled(it, maxPx) } }
    }
    Box(modifier.background(Palette.surfaceRaised)) {
        bmp?.let { Image(it.asImageBitmap(), contentDescription = "Skin selfie", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    }
}

private fun decodeSampled(bytes: ByteArray, maxPx: Int): Bitmap? {
    val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, b)
    var s = 1
    while (maxOf(b.outWidth, b.outHeight) / (s * 2) >= maxPx) s *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s })
}

/** Two days side by side under a draggable divider: before on the left, after on the right. */
@Composable
private fun CompareCard(photoDays: List<String>, refresh: Int) {
    val ctx = LocalContext.current
    var before by remember(photoDays.size) { mutableStateOf(photoDays.first()) }
    var after by remember(photoDays.size) { mutableStateOf(photoDays.last()) }
    var split by remember { mutableFloatStateOf(0.5f) }
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Before and after", style = NoopType.headline, color = Palette.textPrimary)
            BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(RoundedCornerShape(18.dp))) {
                val w = constraints.maxWidth.toFloat()
                SkinPhoto(after, refresh, Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().drawWithContent {
                    clipRect(right = size.width * split) { this@drawWithContent.drawContent() }
                }) { SkinPhoto(before, refresh, Modifier.fillMaxSize()) }
                val handleX = with(LocalDensity.current) { (w * split).toDp() }
                Box(
                    Modifier.fillMaxHeight().width(28.dp).offset(x = handleX - 14.dp)
                        .pointerInput(w) {
                            detectHorizontalDragGestures { _, drag -> split = (split + drag / w).coerceIn(0.02f, 0.98f) }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.fillMaxHeight().width(2.dp).background(androidx.compose.ui.graphics.Color.White))
                    Box(Modifier.size(22.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Color.White))
                }
                Text(LocalDate.parse(before).format(skinShortFmt), style = NoopType.footnote, color = androidx.compose.ui.graphics.Color.White,
                    modifier = Modifier.align(Alignment.TopStart).padding(10.dp))
                Text(LocalDate.parse(after).format(skinShortFmt), style = NoopType.footnote, color = androidx.compose.ui.graphics.Color.White,
                    modifier = Modifier.align(Alignment.TopEnd).padding(10.dp))
            }
            Text("Drag the line to compare. Pick the two days:", style = NoopType.footnote, color = Palette.textTertiary)
            SkinDayRow("Before", photoDays, before) { before = it }
            SkinDayRow("After", photoDays, after) { after = it }
        }
    }
}

@Composable
private fun SkinDayRow(label: String, days: List<String>, selected: String, onPick: (String) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = NoopType.footnote, color = Palette.textSecondary, modifier = Modifier.width(56.dp))
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(days.size) { i ->
                val d = days[i]
                SkinChip(LocalDate.parse(d).format(skinShortFmt), d == selected) { onPick(d) }
            }
        }
    }
}

@Composable
private fun SkinReminderCard() {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(com.noop.alarm.SkinReminder.enabled(ctx)) }
    var minute by remember { mutableIntStateOf(com.noop.alarm.SkinReminder.minuteOfDay(ctx)) }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) { on = true; com.noop.alarm.SkinReminder.set(ctx, true, minute) }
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
                    Text("Daily selfie reminder", style = NoopType.body, color = Palette.textPrimary)
                    Text("A nudge at the same time each day, skipped once you've taken today's.",
                        style = NoopType.footnote, color = Palette.textTertiary)
                }
                androidx.compose.material3.Switch(
                    checked = on,
                    onCheckedChange = { want ->
                        if (want && needsPermission()) askPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        else { on = want; com.noop.alarm.SkinReminder.set(ctx, want, minute) }
                    },
                )
            }
            if (on) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .clickable(role = Role.Button) {
                            android.app.TimePickerDialog(ctx, { _, h, m ->
                                minute = h * 60 + m
                                com.noop.alarm.SkinReminder.set(ctx, true, minute)
                            }, minute / 60, minute % 60, android.text.format.DateFormat.is24HourFormat(ctx)).show()
                        }
                        .padding(vertical = 6.dp),
                ) {
                    Text("Reminder time", style = NoopType.body, color = Palette.textSecondary, modifier = Modifier.weight(1f))
                    Text(timeText, style = NoopType.headline, color = DotMatrix.AURORA[1])
                }
            }
        }
    }
}
