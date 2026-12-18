package com.noop.data

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Daily skincare log (Android-only, Boop): one selfie and a short check-in per day.
 *
 * Photos live in the app's private files (`files/skin/<yyyy-MM-dd>.jpg`), downscaled and re-encoded so
 * no camera EXIF (location, device) is kept. They are never sent anywhere: no AI reads them. Check-ins
 * (rating, tags, routine, note) are JSON in SharedPreferences. Both ride in `.noopbak` backups
 * (`skin.json` plus one `skin/<day>.jpg` entry per photo).
 */
object SkinStore {

    data class Entry(
        val day: String,
        /** 1 (rough) to 5 (great), or 0 when not rated. */
        val rating: Int = 0,
        val tags: List<String> = emptyList(),
        val am: Boolean = false,
        val pm: Boolean = false,
        val note: String = "",
    ) {
        val isEmpty: Boolean get() = rating == 0 && tags.isEmpty() && !am && !pm && note.isBlank()
    }

    /** The tag chips offered on the check-in. Stored verbatim. */
    val TAGS = listOf("Clear", "Breakout", "Dry", "Oily", "Redness", "Irritated", "Glowing", "Puffy")

    private const val PREFS = "noop_skin"
    private const val KEY = "entries"
    const val BACKUP_ENTRY_NAME = "skin.json"
    const val BACKUP_PHOTO_DIR = "skin/"
    private const val BACKUP_FORMAT = 1
    private const val MAX_SIDE = 1440
    private val DAY = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun photoDir(ctx: Context): File = File(ctx.applicationContext.filesDir, "skin").apply { mkdirs() }

    /** The encrypted selfie for [day] ([SkinCrypto] format). */
    fun sealedFile(ctx: Context, day: String): File = File(photoDir(ctx), "$day.bsk")
    /** A selfie saved before encryption existed; encrypted in place the first time it is read. */
    private fun legacyFile(ctx: Context, day: String): File = File(photoDir(ctx), "$day.jpg")

    fun hasPhoto(ctx: Context, day: String): Boolean =
        sealedFile(ctx, day).let { it.exists() && it.length() > 0 } || legacyFile(ctx, day).let { it.exists() && it.length() > 0 }

    /** Days with a selfie, oldest first. */
    fun photoDays(ctx: Context): List<String> =
        (photoDir(ctx).listFiles() ?: emptyArray())
            .mapNotNull { f -> f.name.removeSuffix(".bsk").removeSuffix(".jpg").takeIf { DAY.matches(it) && it != f.name } }
            .distinct()
            .sorted()

    /** [day]'s selfie as plain JPEG bytes (decrypted in memory only), or null when there is none. */
    @Synchronized
    fun readPhoto(ctx: Context, day: String): ByteArray? {
        val sealed = sealedFile(ctx, day)
        if (sealed.exists()) return runCatching { SkinCrypto.decrypt(sealed.readBytes()) }.getOrNull()
        val legacy = legacyFile(ctx, day)
        if (!legacy.exists()) return null
        val plain = legacy.readBytes()
        // One-time migration: encrypt the old plain file, then remove it.
        runCatching { writeSealed(ctx, day, plain); legacy.delete() }
        return plain
    }

    /** Encrypt every plain selfie left from before encryption (call once in the background). */
    fun migrateLegacy(ctx: Context) {
        (photoDir(ctx).listFiles() ?: emptyArray()).filter { it.name.endsWith(".jpg") }.forEach { f ->
            val day = f.name.removeSuffix(".jpg")
            if (DAY.matches(day)) readPhoto(ctx, day)
        }
    }

    private fun writeSealed(ctx: Context, day: String, jpeg: ByteArray) {
        val target = sealedFile(ctx, day)
        val tmp = File(target.parentFile, "$day.tmp")
        tmp.writeBytes(SkinCrypto.encrypt(jpeg))
        if (!tmp.renameTo(target)) { target.delete(); tmp.renameTo(target) }
    }

    @Synchronized
    fun entries(ctx: Context): Map<String, Entry> = decode(prefs(ctx).getString(KEY, null))

    fun entry(ctx: Context, day: String): Entry = entries(ctx)[day] ?: Entry(day)

    @Synchronized
    fun save(ctx: Context, e: Entry) {
        val map = entries(ctx).toMutableMap()
        if (e.isEmpty) map.remove(e.day) else map[e.day] = e.copy(note = e.note.take(500))
        prefs(ctx).edit().putString(KEY, encode(map.values)).apply()
    }

    /**
     * Store [source] as [day]'s selfie: EXIF rotation applied, downscaled, re-encoded (every metadata
     * field dropped), the capture time stamped in the bottom-left corner, then encrypted.
     * [fromCamera]: the photo was just taken, so "now" is its time; a gallery photo uses its own EXIF
     * capture time when it has one.
     */
    fun savePhoto(ctx: Context, source: Uri, day: String, fromCamera: Boolean) {
        val takenAt = (if (fromCamera) null else exifTakenAt(ctx, source)) ?: System.currentTimeMillis()
        val jpeg = com.noop.ai.BpPhotoReader.loadJpeg(ctx, source, maxSide = MAX_SIDE, quality = 92)
        writeSealed(ctx, day, stamp(jpeg, stampText(takenAt)))
    }

    fun deletePhoto(ctx: Context, day: String) { sealedFile(ctx, day).delete(); legacyFile(ctx, day).delete() }

    /** "Mon 15 Dec 2026 · 8:04 AM" in the phone's locale. */
    fun stampText(epochMs: Long, locale: java.util.Locale = java.util.Locale.getDefault(),
                  zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
        val t = java.time.Instant.ofEpochMilli(epochMs).atZone(zone)
        val date = t.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM yyyy", locale))
        val time = t.format(java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT).withLocale(locale))
        return "$date \u00B7 $time"
    }

    /** The photo's own capture time from EXIF (DateTimeOriginal, else DateTime), or null. */
    private fun exifTakenAt(ctx: Context, uri: Uri): Long? = runCatching {
        ctx.contentResolver.openInputStream(uri)?.use { s ->
            val exif = android.media.ExifInterface(s)
            val raw = exif.getAttribute(android.media.ExifInterface.TAG_DATETIME_ORIGINAL)
                ?: exif.getAttribute(android.media.ExifInterface.TAG_DATETIME) ?: return@use null
            java.time.LocalDateTime.parse(raw.trim(), java.time.format.DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss"))
                .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        }
    }.getOrNull()

    /** Burn [text] into the bottom-left corner: white, with a soft dark backing so it reads on any skin or light. */
    private fun stamp(jpeg: ByteArray, text: String): ByteArray {
        val src = android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return jpeg
        val bmp = src.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
        src.recycle()
        val canvas = android.graphics.Canvas(bmp)
        val size = bmp.width * 0.034f
        val pad = bmp.width * 0.03f
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = size
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
            setShadowLayer(size * 0.25f, 0f, 0f, android.graphics.Color.argb(200, 0, 0, 0))
        }
        val w = paint.measureText(text)
        val back = android.graphics.Paint().apply { color = android.graphics.Color.argb(110, 0, 0, 0) }
        val baseline = bmp.height - pad
        canvas.drawRoundRect(pad * 0.6f, baseline - size * 1.25f, pad + w + pad * 0.4f, baseline + size * 0.45f,
            size * 0.3f, size * 0.3f, back)
        canvas.drawText(text, pad, baseline, paint)
        return java.io.ByteArrayOutputStream().use { out ->
            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out)
            bmp.recycle()
            out.toByteArray()
        }
    }

    /** Consecutive days up to [today] (or yesterday, if today has none yet) with a selfie. */
    fun streak(photoDays: Set<String>, today: java.time.LocalDate): Int {
        var d = if (today.toString() in photoDays) today else today.minusDays(1)
        var n = 0
        while (d.toString() in photoDays) { n++; d = d.minusDays(1) }
        return n
    }

    fun exportJson(ctx: Context): String =
        JSONObject().put("version", BACKUP_FORMAT).put("days", JSONArray(encode(entries(ctx).values))).toString()

    /** Replace check-ins from a backup's `skin.json`. Returns the day count, or null when rejected. */
    @Synchronized
    fun replaceAllFromJson(ctx: Context, json: String): Int? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        if (root.optInt("version", -1) !in 1..BACKUP_FORMAT) return null
        val arr = root.optJSONArray("days") ?: return null
        val map = decode(arr.toString())
        prefs(ctx).edit().putString(KEY, encode(map.values)).apply()
        return map.size
    }

    /** Encrypt restored photos from [staged] into the photo folder (a day in the backup replaces this phone's). */
    fun restorePhotos(ctx: Context, staged: File): Int {
        val files = staged.listFiles()?.filter { DAY.matches(it.name.removeSuffix(".jpg")) && it.length() > 0 } ?: return 0
        var n = 0
        for (f in files) {
            val day = f.name.removeSuffix(".jpg")
            runCatching { writeSealed(ctx, day, f.readBytes()); legacyFile(ctx, day).delete(); n++ }
        }
        return n
    }

    /** True when [name] (a zip entry's file name) is a selfie this store wrote. */
    fun isPhotoName(name: String): Boolean = name.endsWith(".jpg") && DAY.matches(name.removeSuffix(".jpg"))

    internal fun encode(entries: Collection<Entry>): String = JSONArray().apply {
        for (e in entries.sortedBy { it.day }) put(JSONObject().apply {
            put("day", e.day)
            if (e.rating in 1..5) put("r", e.rating)
            if (e.tags.isNotEmpty()) put("t", JSONArray(e.tags))
            if (e.am) put("am", true)
            if (e.pm) put("pm", true)
            if (e.note.isNotBlank()) put("n", e.note)
        })
    }.toString()

    internal fun decode(raw: String?): Map<String, Entry> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val day = o.optString("day").takeIf { DAY.matches(it) } ?: return@mapNotNull null
                val t = o.optJSONArray("t")
                Entry(
                    day = day,
                    rating = o.optInt("r", 0).takeIf { it in 1..5 } ?: 0,
                    tags = if (t == null) emptyList() else (0 until t.length()).map { t.optString(it) }.filter { it.isNotBlank() },
                    am = o.optBoolean("am", false),
                    pm = o.optBoolean("pm", false),
                    note = o.optString("n", ""),
                )
            }.associateBy { it.day }
        }.getOrDefault(emptyMap())
    }

    /**
     * Pure: mean skin rating on days after a long night (>= [hours] h asleep) vs a short one, or null until
     * each side has [minEach] rated days. [sleepMinByDay] is keyed by the wake day, like daily metrics.
     */
    data class SleepLink(val longMean: Double, val longN: Int, val shortMean: Double, val shortN: Int)

    fun sleepLink(ratings: Map<String, Int>, sleepMinByDay: Map<String, Double>, hours: Double = 7.0, minEach: Int = 3): SleepLink? {
        val long = ArrayList<Int>(); val short = ArrayList<Int>()
        for ((day, r) in ratings) {
            if (r !in 1..5) continue
            val s = sleepMinByDay[day] ?: continue
            if (s >= hours * 60) long.add(r) else short.add(r)
        }
        if (long.size < minEach || short.size < minEach) return null
        return SleepLink(long.average(), long.size, short.average(), short.size)
    }
}
