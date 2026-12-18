package com.noop.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import java.util.Locale
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Boop's own guided sound for a Wim Hof session, all generated on the phone (no recordings):
 *  - a spoken coach through the system text-to-speech voice,
 *  - a breath "whoosh" (filtered noise) that swells on each breath in and falls on each breath out,
 *    timed to the chosen pace,
 *  - a soft ambient drone under the whole session, and a chime for milestones.
 *
 * One synth thread writes a continuous stream to an [AudioTrack] (media volume); the session only sets
 * targets ([breatheIn], [breatheOut], [quiet], [chime]). Safe to call from the UI thread.
 */
class WimHofAudio(context: Context) {
    private val appContext = context.applicationContext
    @Volatile private var ttsReady = false
    private val tts: TextToSpeech = TextToSpeech(appContext) { status ->
        if (status == TextToSpeech.SUCCESS) {
            ttsReady = true
            runCatching {
                tts.language = Locale.getDefault()
                // Calm: slower and a little lower than the system default.
                tts.setSpeechRate(0.8f)
                tts.setPitch(0.86f)
                applyVoice()
                tts.setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                )
            }
        }
    }

    /** The chosen system voice by name, or null for the default. Applied once the engine is ready. */
    @Volatile var voiceName: String? = null
        set(v) { field = v; applyVoice() }

    /** Breath-sound loudness, 0..1. */
    @Volatile var breathVolume: Float = 0f

    val isReady: Boolean get() = ttsReady

    /** Offline voices for the phone's language, best quality first, as (name, label). */
    fun voices(): List<Pair<String, String>> {
        if (!ttsReady) return emptyList()
        val lang = Locale.getDefault().language
        return runCatching {
            tts.voices.orEmpty()
                .filter { it.locale.language == lang && !it.isNetworkConnectionRequired }
                .sortedWith(compareByDescending<android.speech.tts.Voice> { it.quality }.thenBy { it.name })
                .mapIndexed { i, v -> v.name to "Voice ${i + 1} · ${v.locale.displayCountry.ifBlank { v.locale.displayLanguage }}" }
        }.getOrDefault(emptyList())
    }

    /** Say a short sample in the current voice. */
    fun preview() = say("Breathe in deeply, and let it go. Relax.")

    private fun applyVoice() {
        if (!ttsReady) return
        val name = voiceName ?: return
        runCatching { tts.voices.orEmpty().firstOrNull { it.name == name }?.let { tts.voice = it } }
    }

    // ── synth state, read by the audio thread ──
    private val sampleRate = 22050
    @Volatile private var running = false
    @Volatile private var ambientOn = false
    /** Breath envelope: ramps from [envFrom] to [envTo] over [envSamples] starting at [envStart]. */
    @Volatile private var envFrom = 0f
    @Volatile private var envTo = 0f
    @Volatile private var cutFrom = 300f
    @Volatile private var cutTo = 300f
    @Volatile private var envStart = 0L
    @Volatile private var envSamples = 1L
    @Volatile private var chimeAt = -1L
    @Volatile private var clock = 0L
    private var thread: Thread? = null
    private var track: AudioTrack? = null

    /** Start the stream (and the ambient drone when [ambient]). Idempotent. */
    fun start(ambient: Boolean = true) {
        ambientOn = ambient
        if (running) return
        val minBuf = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(maxOf(minBuf, 4096))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return
        track = t
        running = true
        t.play()
        thread = Thread({ synthLoop(t) }, "wimhof-audio").apply { isDaemon = true; start() }
    }

    /** A breath in lasting [ms]: the whoosh swells and brightens. */
    fun breatheIn(ms: Long) = ramp(to = 1f, cutoffTo = 2600f, ms = ms)

    /** A breath out lasting [ms]: the whoosh falls and darkens. */
    fun breatheOut(ms: Long) = ramp(to = 0f, cutoffTo = 220f, ms = ms)

    /** Fade the breath sound out (holds). */
    fun quiet(ms: Long = 600) = ramp(to = 0f, cutoffTo = 220f, ms = ms)

    /** A soft bell. */
    fun chime() { chimeAt = clock }

    fun setAmbient(on: Boolean) { ambientOn = on }

    /** Speak [text]; [queue] waits for the current line instead of interrupting it. */
    fun say(text: String, queue: Boolean = false) {
        if (!ttsReady) return
        runCatching {
            tts.speak(text, if (queue) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH, null, "wh${text.hashCode()}")
        }
    }

    /** Stop speech and silence the stream, keeping the engine ready. */
    fun hush() {
        runCatching { tts.stop() }
        quiet(200)
        ambientOn = false
    }

    fun stop() {
        hush()
        running = false
        thread = null
        runCatching { track?.stop() }
        runCatching { track?.release() }
        track = null
    }

    fun release() {
        stop()
        runCatching { tts.shutdown() }
    }

    private fun ramp(to: Float, cutoffTo: Float, ms: Long) {
        val (curEnv, curCut) = current()
        envFrom = curEnv; cutFrom = curCut
        envTo = to; cutTo = cutoffTo
        envSamples = maxOf(1L, ms * sampleRate / 1000)
        envStart = clock
    }

    /** Where the breath envelope is right now, so a new ramp starts from it without a click. */
    private fun current(): Pair<Float, Float> {
        val p = ((clock - envStart).toFloat() / envSamples).coerceIn(0f, 1f)
        val s = (0.5f - 0.5f * kotlin.math.cos(PI.toFloat() * p))
        return (envFrom + (envTo - envFrom) * s) to (cutFrom + (cutTo - cutFrom) * s)
    }

    private fun synthLoop(t: AudioTrack) {
        val buf = ShortArray(512)
        val rnd = Random(7)
        var lp1 = 0f
        var lp2 = 0f
        var ambient = 0f
        val twoPi = (2 * PI).toFloat()
        val drone = floatArrayOf(110f, 164.81f, 220f, 329.63f)
        val droneAmp = floatArrayOf(0.5f, 0.3f, 0.22f, 0.08f)
        val dronePhase = FloatArray(drone.size)
        var chimePhase = 0f
        var chimePhase2 = 0f
        while (running) {
            for (i in buf.indices) {
                val (env, cut) = current()
                // Breath: white noise through two one-pole low-passes, so the cutoff glide reads as air.
                val a = 1f - exp(-twoPi * cut / sampleRate)
                val n = rnd.nextFloat() * 2f - 1f
                lp1 += a * (n - lp1)
                lp2 += a * (lp1 - lp2)
                var s = lp2 * env * env * 1.6f * breathVolume

                // Ambient drone, faded in and out smoothly, with a slow swell.
                ambient += ((if (ambientOn) 1f else 0f) - ambient) * 0.00008f
                if (ambient > 0.0005f) {
                    val swell = 0.75f + 0.25f * sin(twoPi * clock / (sampleRate * 9f))
                    var d = 0f
                    for (k in drone.indices) {
                        dronePhase[k] += twoPi * drone[k] / sampleRate
                        if (dronePhase[k] > twoPi) dronePhase[k] -= twoPi
                        d += sin(dronePhase[k]) * droneAmp[k]
                    }
                    s += d * 0.045f * ambient * swell
                }

                // Chime: two detuned partials with an exponential decay over ~2.5 s.
                val since = clock - chimeAt
                if (chimeAt >= 0 && since < sampleRate * 3L) {
                    val decay = exp(-since / (sampleRate * 0.7f))
                    chimePhase += twoPi * 880f / sampleRate
                    chimePhase2 += twoPi * 1318.5f / sampleRate
                    s += (sin(chimePhase) * 0.6f + sin(chimePhase2) * 0.25f) * 0.22f * decay
                }

                clock++
                buf[i] = (s.coerceIn(-1f, 1f) * 32767f * 0.8f).toInt().toShort()
            }
            if (t.write(buf, 0, buf.size) < 0) break
        }
    }
}

/** What the session plays. Stored by name. */
enum class WimHofSound(val label: String) {
    OFF("Off"),
    TONES("Tones"),
    GUIDED("Guided"),
    MY_AUDIO("My audio"),
}
