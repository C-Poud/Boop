package com.noop.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.analytics.WimHof
import com.noop.analytics.WimHofScript
import com.noop.analytics.WimHofTimeline
import com.noop.data.WimHofStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// MARK: - Wim Hof breathing
//
// A guided session on the Breathe screen: power breaths paced by a growing and shrinking circle (with an
// optional soft tone, and the strap's buzz at each phase change when it is connected), a breath hold
// timed until you tap "Breathe in", then a 15-second recovery breath. Hold times are saved per round so
// progress shows over weeks. The screen stays awake for the whole session.

private enum class WhPhase { Idle, GetReady, Breathing, Retention, Recovery, PlayAlong, Done }

@Composable
internal fun WimHofMode(viewModel: AppViewModel, live: com.noop.ble.LiveState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val bpm by viewModel.bpm.collectAsStateWithLifecycle()

    var config by remember { mutableStateOf(WimHofStore.config(ctx)) }
    var sound by remember {
        mutableStateOf(WimHofSound.entries.firstOrNull { it.name == WimHofStore.soundMode(ctx) } ?: WimHofSound.OFF)
    }
    var sessions by remember { mutableStateOf(WimHofStore.sessions(ctx)) }
    // Next-morning recovery after breathing days vs other days, from the wearer's daily scores.
    var mornings by remember { mutableStateOf<List<com.noop.analytics.WimHofEffect.Morning>>(emptyList()) }
    LaunchedEffect(Unit) {
        mornings = runCatching {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.noop.ai.WimHofCoachContext.mornings(viewModel.repo.daysMerged(viewModel.activeStrapId))
            }
        }.getOrDefault(emptyList())
    }
    var showSafety by remember { mutableStateOf(false) }

    var phase by remember { mutableStateOf(WhPhase.Idle) }
    var round by remember { mutableIntStateOf(1) }
    var breath by remember { mutableIntStateOf(0) }
    var inhaling by remember { mutableStateOf(false) }
    var countdown by remember { mutableIntStateOf(0) }
    var retentionStart by remember { mutableLongStateOf(0L) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val holds = remember { mutableStateListOf<Int>() }
    // Heart rate once a second through the session, and which part of the round each stretch was.
    val hrTrace = remember { mutableStateListOf<Int>() }
    val segments = remember { mutableStateListOf<WimHof.Segment>() }
    var segPart by remember { mutableStateOf<WimHof.Part?>(null) }
    var segStart by remember { mutableIntStateOf(0) }
    var gate by remember { mutableStateOf<CompletableDeferred<Unit>?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var startedAt by remember { mutableLongStateOf(0L) }
    var finished by remember { mutableStateOf<WimHof.Session?>(null) }
    var newBest by remember { mutableStateOf(false) }
    // Guided hold length for the current round; null = open-ended (unguided, or after Keep holding).
    var holdTarget by remember { mutableStateOf<Int?>(null) }

    val tone = remember { BreathTonePlayer(ctx) }
    val audio = remember {
        WimHofAudio(ctx).apply { voiceName = WimHofStore.voice(ctx); breathVolume = WimHofStore.breathVolume(ctx) }
    }
    var breathVolume by remember { mutableStateOf(WimHofStore.breathVolume(ctx)) }
    var voices by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var voiceName by remember { mutableStateOf(WimHofStore.voice(ctx)) }
    // The system voice list is only readable once text-to-speech has started.
    LaunchedEffect(Unit) {
        repeat(20) {
            if (audio.isReady) { voices = audio.voices(); return@LaunchedEffect }
            delay(250)
        }
    }
    // My audio: the wearer's own guided recording, played while Boop times holds and records heart rate.
    var audioUri by remember { mutableStateOf(WimHofStore.audioUri(ctx)) }
    var audioName by remember { mutableStateOf(WimHofStore.audioName(ctx)) }
    var player by remember { mutableStateOf<android.media.MediaPlayer?>(null) }
    var playPosMs by remember { mutableIntStateOf(0) }
    var playDurMs by remember { mutableIntStateOf(0) }
    var holding by remember { mutableStateOf(false) }
    var audioError by remember { mutableStateOf<String?>(null) }
    var audioWarning by remember { mutableStateOf(WimHofTimeline.lengthProblem(WimHofStore.audioDurationMs(ctx))) }
    val pickAudio = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val name = runCatching {
                ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull() ?: "Audio file"
            // Check the length against the timeline the hands-free session follows.
            val durMs = runCatching {
                android.media.MediaMetadataRetriever().run {
                    try {
                        setDataSource(ctx, uri)
                        extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    } finally { release() }
                }
            }.getOrNull()
            audioUri = uri.toString(); audioName = name; audioError = null
            audioWarning = WimHofTimeline.lengthProblem(durMs)
            WimHofStore.setAudio(ctx, audioUri, name, durMs)
            sound = WimHofSound.MY_AUDIO; WimHofStore.setSoundMode(ctx, sound.name)
        }
    }
    DisposableEffect(Unit) {
        onDispose { job?.cancel(); tone.release(); audio.release(); runCatching { player?.release() }; player = null }
    }

    // Keep the screen on while a session runs: nobody should have to touch the phone mid-hold.
    val view = LocalView.current
    val active = phase != WhPhase.Idle && phase != WhPhase.Done
    DisposableEffect(active) {
        view.keepScreenOn = active
        onDispose { view.keepScreenOn = false }
    }
    // Record the strap's live heart rate once a second while a session runs (0 when there is no reading).
    LaunchedEffect(active) {
        while (active) {
            hrTrace.add(viewModel.bpm.value?.takeIf { it in 30..230 } ?: 0)
            delay(1000)
        }
    }
    // The hold timer ticks only while holding.
    LaunchedEffect(phase) {
        while (phase == WhPhase.Retention) { nowMs = System.currentTimeMillis(); delay(200) }
    }
    // Play-along: follow the audio position and tick the hold timer.
    LaunchedEffect(phase) {
        while (phase == WhPhase.PlayAlong) {
            nowMs = System.currentTimeMillis()
            runCatching { player?.let { playPosMs = it.currentPosition } }
            delay(250)
        }
    }
    val canBuzz = live.bonded && live.encryptedBond
    fun strapCue(loops: Int) { if (canBuzz) runCatching { viewModel.buzz(loops = loops, gate = HapticPrefs.BREATHING) } }

    // Close the open part at the current second and start [part] (null just closes it).
    fun mark(part: WimHof.Part?) {
        val now = hrTrace.size
        segPart?.let { if (now > segStart) segments += WimHof.Segment(segStart, now, it) }
        segPart = part
        segStart = now
    }

    fun finish() {
        mark(null)
        val bestBefore = WimHof.personalBest(sessions)
        val trace = hrTrace.toList()
        val s = WimHof.Session(
            startedAt / 1000, holds.toList(), config.breaths, config.pace,
            hr = if (WimHof.hasHr(trace)) trace else emptyList(),
            segments = segments.toList(),
        )
        if (s.retentionsSec.isNotEmpty()) {
            WimHofStore.add(ctx, s)
            sessions = WimHofStore.sessions(ctx)
            finished = s
            newBest = s.best > bestBefore && bestBefore > 0
        } else {
            finished = null
            newBest = false
        }
        phase = WhPhase.Done
        inhaling = false
        if (sound == WimHofSound.GUIDED) {
            audio.quiet()
            if (finished != null) audio.chime()
            scope.launch { delay(6000); if (phase == WhPhase.Done) audio.stop() }
        }
    }

    fun stopPlayer() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
    }

    // End a play-along session: a hold in progress still counts.
    fun finishPlayAlong() {
        if (phase != WhPhase.PlayAlong) return
        if (holding) {
            val held = ((System.currentTimeMillis() - retentionStart) / 1000).toInt()
            if (held >= WimHof.MIN_RETENTION_SEC) holds += held
            holding = false
        }
        stopPlayer()
        finish()
    }

    fun startPlayAlong() {
        val uri = audioUri?.let { android.net.Uri.parse(it) } ?: return
        holds.clear(); finished = null; newBest = false; holding = false; audioError = null
        hrTrace.clear(); segments.clear(); segPart = null; segStart = 0
        playPosMs = 0; playDurMs = 0
        startedAt = System.currentTimeMillis()
        val mp = runCatching {
            android.media.MediaPlayer().apply {
                setAudioAttributes(
                    android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                )
                setDataSource(ctx, uri)
                setOnPreparedListener { it.start(); playDurMs = it.duration }
                setOnCompletionListener { finishPlayAlong() }
                setOnErrorListener { _, _, _ ->
                    audioError = "The audio stopped playing. Pick the file again if it moved."
                    finishPlayAlong(); true
                }
                prepareAsync()
            }
        }.getOrElse {
            audioError = "That audio file couldn't be opened. Pick it again."
            return
        }
        player = mp
        phase = WhPhase.PlayAlong
        round = 1
    }

    // Hands-free: as the recording plays, switch breathing / hold / recovery at the timeline's marks, so
    // nothing needs tapping with eyes closed. A hold's time is the recording's hold, measured as it plays.
    LaunchedEffect(phase, playPosMs) {
        if (phase != WhPhase.PlayAlong || playDurMs == 0) return@LaunchedEffect
        val part = WimHofTimeline.partAt(playPosMs)
        if (part == segPart) return@LaunchedEffect
        if (segPart == WimHof.Part.HOLD && holding) {
            val held = ((System.currentTimeMillis() - retentionStart) / 1000).toInt()
            if (held >= WimHof.MIN_RETENTION_SEC) holds += held
            holding = false
        }
        when (part) {
            WimHof.Part.HOLD -> {
                holding = true
                retentionStart = System.currentTimeMillis(); nowMs = retentionStart
                strapCue(2)
            }
            WimHof.Part.RECOVER -> strapCue(1)
            else -> Unit
        }
        mark(part)
        round = WimHofTimeline.holdsStarted(playPosMs) + if (part == WimHof.Part.BREATHE || part == null) 1 else 0
    }

    fun start() {
        val cfg = config.clamped()
        holds.clear(); finished = null; newBest = false
        hrTrace.clear(); segments.clear(); segPart = null; segStart = 0
        startedAt = System.currentTimeMillis()
        val guided = sound == WimHofSound.GUIDED
        val tones = sound == WimHofSound.TONES
        if (guided) audio.start(ambient = true)
        job = scope.launch {
            phase = WhPhase.GetReady
            for (s in WimHof.GET_READY_SECONDS downTo 1) { countdown = s; delay(1000) }
            for (r in 1..cfg.rounds) {
                round = r
                phase = WhPhase.Breathing
                mark(WimHof.Part.BREATHE)
                val script = WimHofScript.round(r, cfg.breaths)
                if (guided) {
                    audio.chime()
                    audio.say(script.intro)
                }
                for (b in 1..cfg.breaths) {
                    breath = b
                    inhaling = true
                    if (tones) tone.play(BreathTone.Inhale)
                    if (guided) {
                        audio.breatheIn(cfg.halfMs)
                        val word = WimHofScript.countdownWord(b, cfg.breaths)
                        if (word != null) audio.say(word)
                        else script.breathCues.firstOrNull { it.at == b }?.let { audio.say(it.text) }
                    }
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    delay(cfg.halfMs)
                    inhaling = false
                    if (tones) tone.play(BreathTone.Exhale)
                    if (guided) audio.breatheOut(cfg.halfMs)
                    delay(cfg.halfMs)
                }
                // Let go: breathe out and hold until the urge to breathe.
                phase = WhPhase.Retention
                mark(WimHof.Part.HOLD)
                retentionStart = System.currentTimeMillis(); nowMs = retentionStart
                strapCue(2)
                if (guided) {
                    audio.quiet()
                    audio.say(WimHofScript.LET_GO)
                }
                val g = CompletableDeferred<Unit>()
                gate = g
                // Guided: the coach's hold lines, and the hold ends on its own at the round's target unless
                // the wearer taps Keep holding. Past the target (or unguided), a chime every 30 seconds.
                holdTarget = if (guided) script.holdTargetSec else null
                val holdCoach = if (guided) launch {
                    val spoken = HashSet<Int>()
                    var nextChime = 30
                    while (true) {
                        delay(250)
                        val sec = ((System.currentTimeMillis() - retentionStart) / 1000).toInt()
                        val target = holdTarget
                        if (target != null) {
                            script.holdCues.firstOrNull { it.at <= sec && it.at !in spoken }?.let {
                                spoken += it.at; audio.say(it.text)
                            }
                            if (sec >= target) { g.complete(Unit); break }
                            nextChime = (sec / 30 + 1) * 30
                        } else if (sec >= nextChime) {
                            audio.chime(); nextChime += 30
                        }
                    }
                } else null
                g.await()
                holdCoach?.cancel()
                holdTarget = null
                gate = null
                val held = ((System.currentTimeMillis() - retentionStart) / 1000).toInt()
                if (held >= WimHof.MIN_RETENTION_SEC) holds += held
                // Recovery breath: in fully, hold.
                phase = WhPhase.Recovery
                mark(WimHof.Part.RECOVER)
                inhaling = true
                strapCue(1)
                if (tones) tone.play(BreathTone.Inhale)
                if (guided) {
                    audio.breatheIn(1800)
                    audio.say(WimHofScript.RECOVERY)
                }
                for (s in cfg.recoverySeconds downTo 1) {
                    countdown = s
                    if (guided && s == 4) audio.say("Three. Two. One.")
                    delay(1000)
                }
                inhaling = false
                strapCue(1)
                if (tones) tone.play(BreathTone.Exhale)
                if (guided) {
                    audio.breatheOut(2000)
                    audio.say(if (r < cfg.rounds) WimHofScript.RELEASE else WimHofScript.RELEASE_LAST)
                }
                delay(if (guided) 2500 else 1500)
            }
            finish()
        }
    }

    fun stop() {
        job?.cancel(); job = null
        audio.hush()
        gate = null
        // A hold in progress when stopping still counts: it was a real hold.
        if (phase == WhPhase.Retention) {
            val held = ((System.currentTimeMillis() - retentionStart) / 1000).toInt()
            if (held >= WimHof.MIN_RETENTION_SEC) holds += held
        }
        finish()
    }

    // A strap double-tap finishes the running session (eyes can stay closed); the wearer's usual
    // double-tap action comes back as soon as the session ends.
    val finishFromStrap by androidx.compose.runtime.rememberUpdatedState {
        if (phase == WhPhase.PlayAlong) finishPlayAlong() else if (active) stop()
    }
    DisposableEffect(active) {
        if (active) viewModel.doubleTapOverride = { finishFromStrap() }
        onDispose { viewModel.doubleTapOverride = null }
    }

    Column(verticalArrangement = Arrangement.spacedBy(Metrics.gap)) {
        if (!active) {
            SafetyCard()
            SettingsCard(
                config = config,
                sound = sound,
                onConfig = { config = it.clamped(); WimHofStore.setConfig(ctx, config) },
                onSound = { sound = it; WimHofStore.setSoundMode(ctx, it.name) },
                breathVolume = breathVolume,
                onBreathVolume = { breathVolume = it; audio.breathVolume = it },
                onBreathVolumeDone = {
                    WimHofStore.setBreathVolume(ctx, breathVolume)
                    // A sample breath at the new level.
                    audio.start(ambient = false)
                    audio.breatheIn(1400)
                    scope.launch { delay(1400); audio.breatheOut(1400); delay(1600); if (!active) audio.stop() }
                },
                voiceLabel = voices.firstOrNull { it.first == voiceName }?.second
                    ?: if (voices.isEmpty()) "Phone default" else "Default",
                canPickVoice = voices.size > 1,
                onNextVoice = {
                    if (voices.isNotEmpty()) {
                        val i = voices.indexOfFirst { it.first == voiceName }
                        val next = voices[(i + 1) % voices.size].first
                        voiceName = next; audio.voiceName = next; WimHofStore.setVoice(ctx, next)
                        audio.preview()
                    }
                },
                onPreview = { audio.preview() },
                audioName = audioName,
                audioWarning = audioWarning,
                onPickAudio = { pickAudio.launch(arrayOf("audio/*")) },
            )
            val myAudio = sound == WimHofSound.MY_AUDIO
            NoopButton(
                text = if (myAudio) "Start with my audio" else "Start ${config.rounds} round${if (config.rounds == 1) "" else "s"}",
                leadingIcon = Icons.Filled.PlayArrow,
                kind = NoopButtonKind.Primary,
                fullWidth = true,
                enabled = !myAudio || audioUri != null,
            ) {
                if (!WimHofStore.safetyAcknowledged(ctx)) showSafety = true
                else if (myAudio) startPlayAlong() else start()
            }
            audioError?.let { Text(it, style = NoopType.footnote, color = Palette.statusCritical) }
            Text(
                if (canBuzz) "Double-tap your strap any time to finish the session. It buzzes twice to confirm."
                else "Connect your strap to feel a buzz when each hold and recovery breath starts, and to finish " +
                    "a session with a double-tap. The session works without it.",
                style = NoopType.footnote, color = Palette.textTertiary,
            )
        } else if (phase == WhPhase.PlayAlong) {
            PlayAlongCard(
                audioName = audioName ?: "My audio",
                posMs = playPosMs, durMs = playDurMs,
                holding = holding,
                holdSec = ((nowMs - retentionStart) / 1000).toInt().coerceAtLeast(0),
                holds = holds, bpm = bpm, hrTrace = hrTrace, segments = segments,
                openPart = segPart, openStart = segStart,
                round = round.coerceAtMost(WimHofTimeline.rounds()),
                part = segPart,
                onFinish = { finishPlayAlong() },
            )
        } else {
            SessionCard(
                phase = phase, config = config, round = round, breath = breath, inhaling = inhaling,
                countdown = countdown,
                holdSec = ((nowMs - retentionStart) / 1000).toInt().coerceAtLeast(0),
                holds = holds, bpm = bpm, hrTrace = hrTrace, segments = segments,
                openPart = segPart, openStart = segStart,
                holdTarget = holdTarget,
                onKeepHolding = { holdTarget = null },
                onBreatheIn = { gate?.complete(Unit) },
                onStop = { stop() },
            )
        }

        if (phase == WhPhase.Done) {
            finished?.let { ResultCard(it, newBest) }
                ?: NoopCard {
                    Text("Session ended before a full hold, so nothing was saved.", style = NoopType.body,
                        color = Palette.textSecondary)
                }
        }

        if (!active && sessions.isNotEmpty()) EffectCard(sessions, mornings)
        if (!active) ProgressCard(sessions) { s ->
            WimHofStore.delete(ctx, s.startedAt)
            sessions = WimHofStore.sessions(ctx)
        }
    }

    if (showSafety) {
        AlertDialog(
            onDismissRequest = { showSafety = false },
            title = { Text("Before you start") },
            text = {
                Text(
                    "Do this sitting or lying down, on dry land. Never in or near water, while driving, " +
                        "standing, or anywhere a blackout could hurt you. Tingling and light-headedness are " +
                        "normal; if you feel unwell, stop and breathe normally. Check with a doctor first if you " +
                        "are pregnant or have epilepsy, a heart condition or high blood pressure.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    WimHofStore.acknowledgeSafety(ctx)
                    showSafety = false
                    if (sound == WimHofSound.MY_AUDIO) startPlayAlong() else start()
                }) { Text("I understand, start") }
            },
            dismissButton = { TextButton(onClick = { showSafety = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SafetyCard() {
    NoopCard(tint = Palette.statusWarning) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = Palette.statusWarning,
                modifier = Modifier.size(20.dp).padding(top = 2.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Sit or lie down", style = NoopType.headline, color = Palette.textPrimary)
                Text("Never practise in water, while driving or standing. Tingling and light-headedness are " +
                    "normal; stop if you feel unwell.", style = NoopType.footnote, color = Palette.textSecondary)
            }
        }
    }
}

@Composable
private fun SettingsCard(
    config: WimHof.Config,
    sound: WimHofSound,
    onConfig: (WimHof.Config) -> Unit,
    onSound: (WimHofSound) -> Unit,
    breathVolume: Float,
    onBreathVolume: (Float) -> Unit,
    onBreathVolumeDone: () -> Unit,
    voiceLabel: String,
    canPickVoice: Boolean,
    onNextVoice: () -> Unit,
    onPreview: () -> Unit,
    audioName: String?,
    audioWarning: String?,
    onPickAudio: () -> Unit,
) {
    val myAudio = sound == WimHofSound.MY_AUDIO
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Overline("Wim Hof method")
            Text("Each round: deep breaths in through the belly and chest, let them go without forcing, then " +
                "breathe out and hold as long as is comfortable. Tap when you need to breathe, take one full " +
                "breath in and hold it for 15 seconds.", style = NoopType.footnote, color = Palette.textSecondary)

            if (!myAudio) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Rounds", style = NoopType.body, color = Palette.textPrimary, modifier = Modifier.weight(1f))
                RoundStep(Icons.Filled.Remove, "Fewer rounds", config.rounds > WimHof.MIN_ROUNDS) {
                    onConfig(config.copy(rounds = config.rounds - 1))
                }
                Text("${config.rounds}", style = NoopType.number(24f), color = Palette.textPrimary,
                    textAlign = TextAlign.Center, modifier = Modifier.width(44.dp))
                RoundStep(Icons.Filled.Add, "More rounds", config.rounds < WimHof.MAX_ROUNDS) {
                    onConfig(config.copy(rounds = config.rounds + 1))
                }
            }
            if (!myAudio) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Breaths per round", style = NoopType.caption, color = Palette.textSecondary)
                SegmentedPillControl(
                    items = WimHof.BREATH_CHOICES,
                    selection = config.breaths.takeIf { it in WimHof.BREATH_CHOICES } ?: 30,
                    label = { "$it" },
                    onSelect = { onConfig(config.copy(breaths = it)) },
                    adaptsToAvailableWidth = true,
                )
            }
            if (!myAudio) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Breathing pace", style = NoopType.caption, color = Palette.textSecondary)
                SegmentedPillControl(
                    items = WimHof.Pace.entries.toList(),
                    selection = config.pace,
                    label = { it.label },
                    onSelect = { onConfig(config.copy(pace = it)) },
                    adaptsToAvailableWidth = true,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Sound", style = NoopType.caption, color = Palette.textSecondary)
                SegmentedPillControl(
                    items = WimHofSound.entries.toList(),
                    selection = sound,
                    label = { it.label },
                    onSelect = onSound,
                    adaptsToAvailableWidth = true,
                )
                Text(
                    when (sound) {
                        WimHofSound.GUIDED -> "A voice coaches each round: deep circular breaths with the last five counted down, a hold " +
                            "of 1:00, then 1:30 (tap Keep holding to go longer), and a 15-second recovery breath. Media volume."
                        WimHofSound.TONES -> "A soft tone on each breath in and out. Follows your ringer."
                        WimHofSound.OFF -> "Silent: follow the circle, and the strap's buzz if it is connected."
                        WimHofSound.MY_AUDIO -> "Plays your own three-round guided recording hands-free: Boop follows its " +
                            "timeline, marks each breathing, hold and recovery, and records your heart rate. No tapping."

                    },
                    style = NoopType.footnote, color = Palette.textTertiary,
                )
            }
            if (myAudio) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("Audio file", style = NoopType.body, color = Palette.textPrimary)
                        Text(audioName ?: "None chosen yet", style = NoopType.footnote, color = Palette.textTertiary,
                            maxLines = 2)
                    }
                    TextButton(onClick = onPickAudio) {
                        Text(if (audioName == null) "Choose" else "Change", color = Palette.accent)
                    }
                }
                if (audioWarning != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = Palette.statusWarning,
                            modifier = Modifier.size(16.dp).padding(top = 1.dp))
                        Text(audioWarning, style = NoopType.footnote, color = Palette.statusWarning)
                    }
                }
            }
            if (sound == WimHofSound.GUIDED) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("Breath sound", style = NoopType.caption, color = Palette.textSecondary, modifier = Modifier.weight(1f))
                        Text(if (breathVolume < 0.02f) "Off" else "${(breathVolume * 100).toInt()}%",
                            style = NoopType.caption, color = Palette.textTertiary)
                    }
                    androidx.compose.material3.Slider(
                        value = breathVolume,
                        onValueChange = onBreathVolume,
                        onValueChangeFinished = onBreathVolumeDone,
                        valueRange = 0f..1f,
                        colors = androidx.compose.material3.SliderDefaults.colors(
                            thumbColor = Palette.textPrimary, activeTrackColor = Palette.accent,
                            inactiveTrackColor = Palette.surfaceRaised,
                        ),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("Coach voice", style = NoopType.body, color = Palette.textPrimary)
                        Text(voiceLabel, style = NoopType.footnote, color = Palette.textTertiary)
                    }
                    TextButton(onClick = onPreview) { Text("Preview", color = Palette.textSecondary) }
                    if (canPickVoice) TextButton(onClick = onNextVoice) { Text("Next voice", color = Palette.accent) }
                }
                Text("The voice is your phone's text-to-speech. For more natural voices, install extra voice data " +
                    "in your phone's settings under Text-to-speech output.", style = NoopType.footnote,
                    color = Palette.textTertiary)
            }
        }
    }
}

@Composable
private fun RoundStep(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(38.dp).clip(CircleShape).background(Palette.surfaceRaised)
            .border(1.dp, Palette.hairline, CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
    ) {
        Icon(icon, contentDescription = null, tint = if (enabled) Palette.textPrimary else Palette.textTertiary,
            modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun SessionCard(
    phase: WhPhase,
    config: WimHof.Config,
    round: Int,
    breath: Int,
    inhaling: Boolean,
    countdown: Int,
    holdSec: Int,
    holds: List<Int>,
    bpm: Int?,
    hrTrace: List<Int>,
    segments: List<WimHof.Segment>,
    openPart: WimHof.Part?,
    openStart: Int,
    holdTarget: Int?,
    onKeepHolding: () -> Unit,
    onBreatheIn: () -> Unit,
    onStop: () -> Unit,
) {
    val tint = when (phase) {
        WhPhase.Retention -> Palette.metricPurple
        WhPhase.Recovery -> Palette.chargeColor
        else -> Palette.metricCyan
    }
    val durMs = when (phase) {
        WhPhase.Breathing -> config.halfMs.toInt()
        WhPhase.Recovery -> 1800
        else -> 1200
    }
    val scale by animateFloatAsState(
        targetValue = when {
            phase == WhPhase.Retention -> 0.42f
            inhaling -> 1f
            else -> 0.42f
        },
        animationSpec = tween(durationMillis = durMs, easing = FastOutSlowInEasing),
        label = "wimhof-orb",
    )
    NoopCard(tint = tint) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Overline(if (phase == WhPhase.GetReady) "Get ready" else "Round $round of ${config.rounds}",
                    modifier = Modifier.weight(1f))
                if (bpm != null) StatePill("$bpm bpm", tone = StrandTone.Accent, pulsing = true)
            }
            Text(
                when (phase) {
                    WhPhase.GetReady -> "Sit comfortably and relax"
                    WhPhase.Breathing -> if (inhaling) "Breathe in fully" else "Let it go"
                    WhPhase.Retention -> "Breathe out and hold"
                    WhPhase.Recovery -> "Breathe in fully and hold"
                    else -> ""
                },
                style = NoopType.title2, color = Palette.textPrimary, textAlign = TextAlign.Center,
            )

            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth(0.8f).aspectRatio(1f)) {
                Canvas(Modifier.fillMaxWidth().aspectRatio(1f)) {
                    val maxR = size.minDimension / 2f
                    drawCircle(tint.copy(alpha = 0.10f), maxR, center)
                    drawCircle(tint.copy(alpha = 0.35f), maxR, center, style = Stroke(1.dp.toPx()))
                    val r = maxR * scale
                    drawCircle(
                        Brush.radialGradient(listOf(tint.copy(alpha = 0.85f), tint.copy(alpha = 0.25f)), center, r),
                        r, center,
                    )
                    // A ring of dots for the breaths of this round.
                    if (phase == WhPhase.Breathing) {
                        val n = config.breaths
                        for (i in 0 until n) {
                            val a = Math.toRadians(-90.0 + 360.0 * i / n)
                            val p = Offset(center.x + (maxR - 6.dp.toPx()) * kotlin.math.cos(a).toFloat(),
                                center.y + (maxR - 6.dp.toPx()) * kotlin.math.sin(a).toFloat())
                            drawCircle(if (i < breath) tint else tint.copy(alpha = 0.25f), 2.4.dp.toPx(), p)
                        }
                    }
                }
                val big = when (phase) {
                    WhPhase.GetReady, WhPhase.Recovery -> "$countdown"
                    WhPhase.Breathing -> "$breath"
                    WhPhase.Retention -> WimHof.mmss(holdSec)
                    else -> ""
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(big, style = NoopType.number(if (phase == WhPhase.Retention) 54f else 64f, weight = FontWeight.Light),
                        color = Palette.textPrimary)
                    Text(
                        when (phase) {
                            WhPhase.Breathing -> "of ${config.breaths}"
                            WhPhase.Retention -> holdTarget?.let { "of ${WimHof.mmss(it)}" } ?: "holding"
                            WhPhase.Recovery -> "seconds"
                            else -> ""
                        },
                        style = NoopType.caption, color = Palette.textSecondary,
                    )
                }
            }

            if (holds.isNotEmpty()) {
                Text(holds.mapIndexed { i, h -> "R${i + 1} ${WimHof.mmss(h)}" }.joinToString("   "),
                    style = NoopType.caption, color = Palette.textSecondary)
            }
            if (WimHof.hasHr(hrTrace)) {
                val live = segments + listOfNotNull(openPart?.let { WimHof.Segment(openStart, hrTrace.size, it) })
                HrSessionChart(hrTrace, live, Modifier.fillMaxWidth().height(70.dp), showLabels = false)
            }

            if (phase == WhPhase.Retention) {
                NoopButton("Breathe in", leadingIcon = Icons.Filled.Air, kind = NoopButtonKind.Primary, fullWidth = true) {
                    onBreatheIn()
                }
                if (holdTarget != null) {
                    NoopButton("Keep holding", kind = NoopButtonKind.Secondary, fullWidth = true) { onKeepHolding() }
                }
            }
            NoopButton("Stop session", leadingIcon = Icons.Filled.Stop, kind = NoopButtonKind.Tertiary, fullWidth = true) {
                onStop()
            }
        }
    }
}

@Composable
private fun ResultCard(s: WimHof.Session, newBest: Boolean) {
    NoopCard(tint = Palette.chargeColor) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Overline("Session complete", modifier = Modifier.weight(1f))
                if (newBest) StatePill("New personal best", tone = StrandTone.Positive)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                WhFigure("Best hold", WimHof.mmss(s.best), Modifier.weight(1f))
                WhFigure("Average", WimHof.mmss(s.average), Modifier.weight(1f))
                WhFigure("Rounds", "${s.retentionsSec.size}", Modifier.weight(1f))
            }
            HoldBars(s.retentionsSec.mapIndexed { i, h -> "R${i + 1}" to h })
            Text("Holds usually get longer each round as the body adjusts.", style = NoopType.footnote,
                color = Palette.textTertiary)
            SessionHeartRate(s)
        }
    }
}

@Composable
private fun WhFigure(label: String, value: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label.uppercase(Locale.getDefault()), style = NoopType.overline.copy(fontSize = 10.sp), color = Palette.textTertiary)
        Text(value, style = NoopType.number(26f, weight = FontWeight.Light), color = Palette.textPrimary)
    }
}

/** Horizontal bars of hold times, longest = full width. */
@Composable
private fun HoldBars(items: List<Pair<String, Int>>) {
    val max = (items.maxOfOrNull { it.second } ?: 1).coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((label, sec) in items) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = NoopType.caption, color = Palette.textSecondary, modifier = Modifier.width(34.dp))
                Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(5.dp)).background(Palette.surfaceRaised)) {
                    Box(Modifier.fillMaxWidth(sec.toFloat() / max).height(10.dp).clip(RoundedCornerShape(5.dp))
                        .background(Palette.metricPurple))
                }
                Text(WimHof.mmss(sec), style = NoopType.caption, color = Palette.textPrimary,
                    textAlign = TextAlign.End, modifier = Modifier.width(48.dp))
            }
        }
    }
}

private val whDateFmt = SimpleDateFormat("EEE d MMM", Locale.getDefault())

@Composable
private fun ProgressCard(sessions: List<WimHof.Session>, onDelete: (WimHof.Session) -> Unit) {
    if (sessions.isEmpty()) return
    var confirm by remember { mutableStateOf<WimHof.Session?>(null) }
    val pb = WimHof.personalBest(sessions)
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Overline("Your progress", modifier = Modifier.weight(1f))
                Text("${sessions.size} session${if (sessions.size == 1) "" else "s"}", style = NoopType.caption,
                    color = Palette.textTertiary)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Filled.EmojiEvents, contentDescription = null, tint = Palette.chargeColor, modifier = Modifier.size(22.dp))
                Text("Personal best ${WimHof.mmss(pb)}", style = NoopType.headline, color = Palette.textPrimary)
            }
            // Best hold per session, oldest to newest, for the last 20 sessions.
            val recent = sessions.takeLast(20)
            val max = recent.maxOf { it.best }.coerceAtLeast(1)
            val barC = Palette.metricPurple
            val pbC = Palette.chargeColor
            Canvas(Modifier.fillMaxWidth().height(90.dp).semantics { contentDescription = "Best hold per session" }) {
                val n = recent.size
                val slot = size.width / maxOf(n, 1)
                val w = (slot * 0.55f).coerceAtMost(14.dp.toPx())
                recent.forEachIndexed { i, s ->
                    val h = size.height * s.best / max
                    val x = slot * i + (slot - w) / 2
                    drawRoundRect(
                        color = if (s.best == pb) pbC else barC.copy(alpha = 0.8f),
                        topLeft = Offset(x, size.height - h),
                        size = androidx.compose.ui.geometry.Size(w, h),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(w / 2, w / 2),
                    )
                }
            }
            Text("Best hold of each session. Tap a session below to see its heart rate.", style = NoopType.footnote,
                color = Palette.textTertiary)
            for (s in sessions.asReversed().take(8)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { confirm = s }
                        .padding(vertical = 6.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(whDateFmt.format(Date(s.startedAt * 1000)), style = NoopType.body, color = Palette.textPrimary)
                        Text(s.retentionsSec.joinToString(" · ") { WimHof.mmss(it) }, style = NoopType.footnote,
                            color = Palette.textTertiary)
                    }
                    Text(WimHof.mmss(s.best), style = NoopType.headline, color = Palette.textPrimary)
                }
            }
        }
    }
    confirm?.let { s ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(whDateFmt.format(Date(s.startedAt * 1000))) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Holds: ${s.retentionsSec.joinToString(", ") { WimHof.mmss(it) }}")
                    SessionHeartRate(s)
                }
            },
            confirmButton = {
                TextButton(onClick = { onDelete(s); confirm = null }) { Text("Delete", color = Palette.statusCritical) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Close") } },
        )
    }
}

/** Today tile: the last Wim Hof session's best hold. Opens Breathe. */
@Composable
internal fun BreathworkTodayTileContent(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val sessions = remember { WimHofStore.sessions(ctx) }
    val last = sessions.lastOrNull()
    val daysAgo = last?.let { ((System.currentTimeMillis() / 1000 - it.startedAt) / 86400).toInt() }
    TodayMiniTile(
        label = "WIM HOF",
        value = last?.let { WimHof.mmss(it.best) } ?: "—",
        unit = if (last != null) " best" else null,
        caption = when {
            last == null -> "Try a session"
            daysAgo == 0 -> "Today · PB ${WimHof.mmss(WimHof.personalBest(sessions))}"
            daysAgo == 1 -> "Yesterday · PB ${WimHof.mmss(WimHof.personalBest(sessions))}"
            else -> "$daysAgo days ago · PB ${WimHof.mmss(WimHof.personalBest(sessions))}"
        },
        onClick = { WimHofLaunch.openOnNextVisit = true; HubNav.navigate(Destination.Breathe.route) },
        modifier = modifier,
    )
}

/** Lets the Today tile open Breathe straight on the Wim Hof mode. */
internal object WimHofLaunch {
    @Volatile var openOnNextVisit: Boolean = false
}


/** A session's heart-rate chart with its summary, or a note when it was recorded without the strap. */
@Composable
private fun SessionHeartRate(s: WimHof.Session) {
    val sum = WimHof.hrSummary(s.hr)
    if (sum == null) {
        Text("No heart rate for this session. Connect your strap before starting to record it.",
            style = NoopType.footnote, color = Palette.textTertiary)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Overline("Heart rate")
        HrSessionChart(s.hr, s.segments, Modifier.fillMaxWidth().height(150.dp), showLabels = true)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            HrLegend(Palette.metricCyan, "Breathing")
            HrLegend(Palette.metricPurple, "Hold")
            HrLegend(Palette.chargeColor, "Recovery")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            WhFigure("Average", "${sum.avg}", Modifier.weight(1f))
            WhFigure("Highest", "${sum.max}", Modifier.weight(1f))
            WhFigure("Lowest", "${sum.min}", Modifier.weight(1f))
        }
        val drops = WimHof.holdDrops(s.hr, s.segments)
        if (drops.any { it != null }) {
            Text(
                drops.mapIndexed { i, d ->
                    "Hold ${i + 1}: " + when {
                        d == null -> "—"
                        d > 0 -> "−$d bpm"
                        d < 0 -> "+${-d} bpm"
                        else -> "steady"
                    }
                }.joinToString("   "),
                style = NoopType.caption, color = Palette.textSecondary,
            )
            Text("How far your heart rate fell from the start of each hold to its lowest point.",
                style = NoopType.footnote, color = Palette.textTertiary)
        }
    }
}

@Composable
private fun HrLegend(color: androidx.compose.ui.graphics.Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(label, style = NoopType.footnote, color = Palette.textTertiary)
    }
}

/**
 * Heart rate across a session as a dot-matrix line over shaded parts (breathing / hold / recovery).
 * Seconds without a reading break the line rather than dragging it to zero.
 */
@Composable
private fun HrSessionChart(
    hr: List<Int>,
    segments: List<WimHof.Segment>,
    modifier: Modifier,
    showLabels: Boolean,
) {
    val lineC = Palette.metricRose
    val breatheC = Palette.metricCyan
    val holdC = Palette.metricPurple
    val recoverC = Palette.chargeColor
    val labelC = Palette.textTertiary
    val sum = WimHof.hrSummary(hr)
    Canvas(modifier.semantics { contentDescription = "Heart rate during the session" + (sum?.let { ", ${it.min} to ${it.max} bpm" } ?: "") }) {
        if (sum == null || hr.size < 2) return@Canvas
        val lo = (sum.min - 5).toFloat()
        val hi = maxOf(sum.max + 5, sum.min + 20).toFloat()
        val left = if (showLabels) 28.dp.toPx() else 0f
        val right = size.width
        val top = 4.dp.toPx()
        val bottom = size.height - 4.dp.toPx()
        val n = (hr.size - 1).coerceAtLeast(1).toFloat()
        fun px(i: Int) = left + (i / n) * (right - left)
        fun py(v: Int) = bottom - ((v - lo) / (hi - lo)) * (bottom - top)
        for (g in segments) {
            val c = when (g.part) {
                WimHof.Part.BREATHE -> breatheC.copy(alpha = 0.10f)
                WimHof.Part.HOLD -> holdC.copy(alpha = 0.20f)
                WimHof.Part.RECOVER -> recoverC.copy(alpha = 0.14f)
            }
            val x0 = px(g.startSec.coerceIn(0, hr.size - 1))
            val x1 = px(g.endSec.coerceIn(0, hr.size - 1))
            if (x1 > x0) drawRect(c, Offset(x0, top), androidx.compose.ui.geometry.Size(x1 - x0, bottom - top))
        }
        if (showLabels) {
            val paint = android.graphics.Paint().apply {
                color = android.graphics.Color.argb((labelC.alpha * 255).toInt(), (labelC.red * 255).toInt(),
                    (labelC.green * 255).toInt(), (labelC.blue * 255).toInt())
                textSize = 9.5.sp.toPx(); isAntiAlias = true
            }
            drawContext.canvas.nativeCanvas.drawText("${sum.max}", 0f, py(sum.max) + paint.textSize / 3f, paint)
            drawContext.canvas.nativeCanvas.drawText("${sum.min}", 0f, py(sum.min) + paint.textSize / 3f, paint)
        }
        // Split the trace at missing seconds so a gap reads as a gap.
        var run = ArrayList<Offset>()
        fun flush() {
            if (run.size >= 2) with(DotMatrix) { dotTrace(run, lineC) }
            else if (run.size == 1) drawCircle(lineC, 1.6.dp.toPx(), run[0])
            run = ArrayList()
        }
        hr.forEachIndexed { i, v -> if (v in 30..230) run.add(Offset(px(i), py(v))) else flush() }
        flush()
    }
}

/** The play-along session: your audio plays; you tap when each hold starts and when you breathe in. */
@Composable
private fun PlayAlongCard(
    audioName: String,
    posMs: Int,
    durMs: Int,
    holding: Boolean,
    holdSec: Int,
    holds: List<Int>,
    bpm: Int?,
    hrTrace: List<Int>,
    segments: List<WimHof.Segment>,
    openPart: WimHof.Part?,
    openStart: Int,
    round: Int,
    part: WimHof.Part?,
    onFinish: () -> Unit,
) {
    val tint = if (holding) Palette.metricPurple else Palette.metricCyan
    NoopCard(tint = tint) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Overline(if (part == null && holds.isEmpty()) "Getting ready" else "Round $round of ${WimHofTimeline.rounds()}",
                    modifier = Modifier.weight(1f))
                if (bpm != null) StatePill("$bpm bpm", tone = StrandTone.Accent, pulsing = true)
            }
            Text(audioName, style = NoopType.caption, color = Palette.textSecondary, maxLines = 1)
            LiquidTube(
                frac = if (durMs > 0) posMs.toDouble() / durMs else 0.0,
                tint = tint, animated = false, modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth()) {
                Text(WimHof.mmss(posMs / 1000), style = NoopType.footnote, color = Palette.textTertiary,
                    modifier = Modifier.weight(1f))
                Text(if (durMs > 0) WimHof.mmss(durMs / 1000) else "", style = NoopType.footnote, color = Palette.textTertiary)
            }
            Text(
                if (holding) WimHof.mmss(holdSec) else when (part) {
                    WimHof.Part.BREATHE -> "Breathing"
                    WimHof.Part.RECOVER -> "Recovery breath"
                    else -> if (holds.isEmpty()) "Relax" else "Cool-down"
                },
                style = NoopType.number(if (holding) 64f else 34f, weight = FontWeight.Light),
                color = Palette.textPrimary,
            )
            Text(if (holding) "holding" else "Eyes closed. Boop follows your audio and records your heart rate.",
                style = NoopType.caption, color = Palette.textSecondary, textAlign = TextAlign.Center)
            if (holds.isNotEmpty()) {
                Text(holds.mapIndexed { i, h -> "R${i + 1} ${WimHof.mmss(h)}" }.joinToString("   "),
                    style = NoopType.caption, color = Palette.textSecondary)
            }
            if (WimHof.hasHr(hrTrace)) {
                val live = segments + listOfNotNull(openPart?.let { WimHof.Segment(openStart, hrTrace.size, it) })
                HrSessionChart(hrTrace, live, Modifier.fillMaxWidth().height(70.dp), showLabels = false)
            }
            NoopButton("Finish session", leadingIcon = Icons.Filled.Stop, kind = NoopButtonKind.Tertiary, fullWidth = true) {
                onFinish()
            }
        }
    }
}

/**
 * Next-morning Charge and HRV after breathing days vs other days (last 60 days). Until both sides have
 * enough mornings it says what it is waiting for. Worded as an association, never as cause.
 */
@Composable
private fun EffectCard(sessions: List<WimHof.Session>, mornings: List<com.noop.analytics.WimHofEffect.Morning>) {
    val zone = java.time.ZoneId.systemDefault()
    val today = java.time.LocalDate.now()
    val effect = remember(sessions, mornings) {
        com.noop.analytics.WimHofEffect.compare(
            sessions.map { com.noop.ai.WimHofCoachContext.sessionDay(it, zone) }.toSet(), mornings, today,
        )
    }
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Overline("Does it help your recovery?")
            if (effect == null) {
                Text(
                    "After a few more breathing days (and a few days without), you'll see how your next-morning " +
                        "Charge and HRV compare.",
                    style = NoopType.body, color = Palette.textSecondary,
                )
                return@Column
            }
            EffectRow("Next-morning Charge", effect.chargeAfter, effect.chargeOther, effect.chargeDiff, "")
            EffectRow("Next-morning HRV", effect.hrvAfter, effect.hrvOther, effect.hrvDiff, " ms")
            Text(
                "After ${effect.afterDays} breathing days vs ${effect.otherDays} other days, last 60 days. " +
                    "A pattern in your own data, not proof: sleep, training and stress matter too.",
                style = NoopType.footnote, color = Palette.textTertiary,
            )
        }
    }
}

@Composable
private fun EffectRow(label: String, after: Double?, other: Double?, diff: Double?, unit: String) {
    fun f(v: Double?) = v?.let { String.format(Locale.getDefault(), "%.0f", it) } ?: "—"
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = NoopType.body, color = Palette.textPrimary)
            Text("after breathing ${f(after)}$unit · other days ${f(other)}$unit", style = NoopType.footnote,
                color = Palette.textTertiary)
        }
        if (diff != null) {
            val rounded = kotlin.math.round(diff).toInt()
            Text(
                (if (rounded > 0) "+" else if (rounded < 0) "−" else "") + "${kotlin.math.abs(rounded)}$unit",
                style = NoopType.number(24f, weight = FontWeight.Light),
                color = when {
                    rounded > 0 -> Palette.statusPositive
                    rounded < 0 -> Palette.statusWarning
                    else -> Palette.textSecondary
                },
            )
        }
    }
}
