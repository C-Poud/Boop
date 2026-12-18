package com.noop.data

import android.content.Context
import com.noop.analytics.WimHof
import org.json.JSONArray
import org.json.JSONObject

/**
 * Wim Hof session history and settings, in a small SharedPreferences file of its own. Sessions are
 * tiny (a handful of hold times each) and capped at [MAX_SESSIONS], so a JSON list is plenty.
 */
object WimHofStore {
    private const val PREFS = "noop_wimhof"
    private const val KEY_SESSIONS = "sessions"
    private const val KEY_ROUNDS = "rounds"
    private const val KEY_BREATHS = "breaths"
    private const val KEY_PACE = "pace"
    private const val KEY_SOUND = "sound"
    private const val KEY_SOUND_MODE = "sound_mode"
    private const val KEY_VOICE = "voice"
    private const val KEY_AUDIO_URI = "audio_uri"
    private const val KEY_AUDIO_NAME = "audio_name"
    private const val KEY_AUDIO_DUR = "audio_dur_ms"
    private const val KEY_BREATH_VOLUME = "breath_volume"
    private const val KEY_SAFETY_ACK = "safety_ack"
    private const val MAX_SESSIONS = 500

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun sessions(ctx: Context): List<WimHof.Session> = decode(prefs(ctx).getString(KEY_SESSIONS, null))

    @Synchronized
    fun add(ctx: Context, session: WimHof.Session) {
        if (session.retentionsSec.isEmpty()) return
        val all = (sessions(ctx) + session).sortedBy { it.startedAt }.takeLast(MAX_SESSIONS)
        prefs(ctx).edit().putString(KEY_SESSIONS, encode(all)).apply()
    }

    @Synchronized
    fun delete(ctx: Context, startedAt: Long) {
        val all = sessions(ctx).filterNot { it.startedAt == startedAt }
        prefs(ctx).edit().putString(KEY_SESSIONS, encode(all)).apply()
    }

    fun config(ctx: Context): WimHof.Config {
        val p = prefs(ctx)
        return WimHof.Config(
            rounds = p.getInt(KEY_ROUNDS, 3),
            breaths = p.getInt(KEY_BREATHS, 30),
            pace = WimHof.Pace.entries.firstOrNull { it.name == p.getString(KEY_PACE, null) } ?: WimHof.Pace.NORMAL,
        ).clamped()
    }

    fun setConfig(ctx: Context, c: WimHof.Config) {
        prefs(ctx).edit().putInt(KEY_ROUNDS, c.rounds).putInt(KEY_BREATHS, c.breaths).putString(KEY_PACE, c.pace.name).apply()
    }

    /** Sound mode by name ("OFF" / "TONES" / "GUIDED"); default guided. An older on/off toggle maps to tones/off. */
    fun soundMode(ctx: Context): String {
        val p = prefs(ctx)
        p.getString(KEY_SOUND_MODE, null)?.let { return it }
        return if (p.contains(KEY_SOUND)) (if (p.getBoolean(KEY_SOUND, false)) "TONES" else "OFF") else "OFF"
    }
    fun setSoundMode(ctx: Context, mode: String) = prefs(ctx).edit().putString(KEY_SOUND_MODE, mode).apply()

    /** The wearer's own guided audio file (a content Uri with a kept read grant) and its display name. */
    fun audioUri(ctx: Context): String? = prefs(ctx).getString(KEY_AUDIO_URI, null)
    fun audioName(ctx: Context): String? = prefs(ctx).getString(KEY_AUDIO_NAME, null)
    fun setAudio(ctx: Context, uri: String?, name: String?, durMs: Long? = null) =
        prefs(ctx).edit().putString(KEY_AUDIO_URI, uri).putString(KEY_AUDIO_NAME, name)
            .putLong(KEY_AUDIO_DUR, durMs ?: -1L).apply()

    /** The chosen file's length in ms, or null when unknown. */
    fun audioDurationMs(ctx: Context): Long? = prefs(ctx).getLong(KEY_AUDIO_DUR, -1L).takeIf { it > 0 }

    fun voice(ctx: Context): String? = prefs(ctx).getString(KEY_VOICE, null)
    fun setVoice(ctx: Context, name: String?) = prefs(ctx).edit().putString(KEY_VOICE, name).apply()

    /** Breath-sound loudness 0..1; default low, so the coach's voice leads. */
    fun breathVolume(ctx: Context): Float = prefs(ctx).getFloat(KEY_BREATH_VOLUME, 0f).coerceIn(0f, 1f)
    fun setBreathVolume(ctx: Context, v: Float) = prefs(ctx).edit().putFloat(KEY_BREATH_VOLUME, v.coerceIn(0f, 1f)).apply()

    fun safetyAcknowledged(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_SAFETY_ACK, false)
    fun acknowledgeSafety(ctx: Context) = prefs(ctx).edit().putBoolean(KEY_SAFETY_ACK, true).apply()

    /** Name of the session history's entry inside a `.noopbak` archive. Android-only. */
    const val BACKUP_ENTRY_NAME = "wimhof.json"
    private const val BACKUP_FORMAT = 1

    /** Every saved session as the `wimhof.json` backup entry, or null when there are none. */
    fun exportJson(ctx: Context): String? {
        val all = sessions(ctx)
        if (all.isEmpty()) return null
        return JSONObject().put("version", BACKUP_FORMAT).put("sessions", JSONArray(encode(all))).toString()
    }

    /**
     * Replace the session history with a backup's `wimhof.json`. A malformed or newer-format entry
     * changes nothing. Returns the number of sessions restored, or null when rejected.
     */
    @Synchronized
    fun replaceAllFromJson(ctx: Context, json: String): Int? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        if (root.optInt("version", -1) !in 1..BACKUP_FORMAT) return null
        val arr = root.optJSONArray("sessions") ?: return null
        val restored = decode(arr.toString()).takeLast(MAX_SESSIONS)
        prefs(ctx).edit().putString(KEY_SESSIONS, encode(restored)).apply()
        return restored.size
    }

    internal fun encode(sessions: List<WimHof.Session>): String = JSONArray().apply {
        for (s in sessions) put(JSONObject().apply {
            put("t", s.startedAt)
            put("r", JSONArray(s.retentionsSec))
            put("b", s.breaths)
            put("p", s.pace.name)
            if (WimHof.hasHr(s.hr)) put("h", JSONArray(s.hr))
            if (s.segments.isNotEmpty()) put("s", JSONArray().apply {
                for (g in s.segments) put(JSONArray().put(g.startSec).put(g.endSec).put(g.part.name))
            })
        })
    }.toString()

    internal fun decode(json: String?): List<WimHof.Session> {
        if (json.isNullOrBlank()) return emptyList()
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        val out = ArrayList<WimHof.Session>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val r = o.optJSONArray("r") ?: continue
            val holds = (0 until r.length()).map { r.optInt(it) }.filter { it > 0 }
            if (holds.isEmpty()) continue
            val h = o.optJSONArray("h")
            val sg = o.optJSONArray("s")
            out += WimHof.Session(
                startedAt = o.optLong("t"),
                retentionsSec = holds,
                breaths = o.optInt("b", 30),
                pace = WimHof.Pace.entries.firstOrNull { it.name == o.optString("p") } ?: WimHof.Pace.NORMAL,
                hr = if (h == null) emptyList() else (0 until h.length()).map { h.optInt(it) },
                segments = if (sg == null) emptyList() else (0 until sg.length()).mapNotNull { i ->
                    val a = sg.optJSONArray(i) ?: return@mapNotNull null
                    val part = WimHof.Part.entries.firstOrNull { it.name == a.optString(2) } ?: return@mapNotNull null
                    WimHof.Segment(a.optInt(0), a.optInt(1), part)
                },
            )
        }
        return out.sortedBy { it.startedAt }
    }
}
