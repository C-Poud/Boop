package com.noop.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Base64
import android.media.ExifInterface
import com.noop.data.BpValidation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * Reads a blood-pressure monitor's display from a photo using the AI provider the user configured for
 * the Coach (their own key). Opt-in: the screen asks once before the first photo is sent, and the
 * result only PRE-FILLS the entry form; nothing is saved until the user confirms the numbers.
 *
 * Only the photo (downscaled, EXIF-stripped by re-encoding) and a fixed instruction are sent. No other
 * health data, names or identifiers go with it.
 */
object BpPhotoReader {

    /** What the model read off the display. [time] is "HH:mm" (24 h) when the display shows a clock. */
    data class Result(val systolic: Int, val diastolic: Int, val pulse: Int?, val time: String?)

    private val JSON = "application/json; charset=utf-8".toMediaType()

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private const val PROMPT =
        "This photo shows the display of a home blood pressure monitor. Read the numbers exactly as shown. " +
            "SYS (systolic, mmHg) is the top/largest number, DIA (diastolic, mmHg) is below it, and PUL/pulse " +
            "(beats per minute) is the smallest, usually next to a heart symbol. Seven-segment digits: read " +
            "carefully (a 7 has no bottom bar, a 1 is a single right-hand bar). If the display shows a clock, " +
            "give it as 24-hour HH:mm (convert AM/PM). Reply with ONLY this JSON, no other text: " +
            "{\"systolic\": int, \"diastolic\": int, \"pulse\": int or null, \"time\": \"HH:mm\" or null}. " +
            "If you cannot read the systolic and diastolic numbers with confidence, reply {\"error\": \"unreadable\"}."

    /** True when the Coach has a provider the reader can call (a key, or a connected Custom server). */
    fun isConfigured(ctx: Context): Boolean {
        val provider = AiKeyStore.readProvider(ctx)
        return if (provider == AiProvider.CUSTOM) {
            AiKeyStore.readCustomConnected(ctx) && AiKeyStore.readCustomBaseUrl(ctx).isNotBlank()
        } else {
            AiKeyStore.read(ctx, provider) != null
        }
    }

    /** The provider name shown in the consent note. */
    fun providerName(ctx: Context): String = AiKeyStore.readProvider(ctx).displayName

    suspend fun read(ctx: Context, image: Uri): Result = parseReply(ask(ctx, image, PROMPT))

    /**
     * Send [image] with [prompt] to the Coach's provider and return the model's raw text reply. Shared by
     * every "read a display from a photo" feature (blood pressure, the weight scale): only the photo
     * (downscaled, EXIF-stripped) and the fixed instruction are sent.
     */
    suspend fun ask(ctx: Context, image: Uri, prompt: String): String = withContext(Dispatchers.IO) {
        val jpeg = loadJpeg(ctx, image)
        val b64 = Base64.encodeToString(jpeg, Base64.NO_WRAP)
        val provider = AiKeyStore.readProvider(ctx)
        val model = AiKeyStore.readModel(ctx, provider)
        val key = AiKeyStore.read(ctx, provider)
        if (key == null && provider != AiProvider.CUSTOM) {
            throw Exception("Add your ${provider.displayName} key in Coach settings to read photos.")
        }
        when (provider) {
            AiProvider.OPENAI -> callOpenAiCompatible(provider.endpoint, model, b64, key, null, prompt)
            AiProvider.ANTHROPIC -> callAnthropic(provider, model, b64, key!!, prompt)
            AiProvider.GEMINI -> callGemini(provider, model, b64, key!!, prompt)
            AiProvider.CUSTOM -> {
                val base = AiCoach.normalizeCustomBaseUrl(AiKeyStore.readCustomBaseUrl(ctx))
                guardCustomUrl(base)
                callOpenAiCompatible("$base/chat/completions", model, b64, key, AiKeyStore.readCustomAuthHeader(ctx), prompt)
            }
        }
    }

    /** Parse the model's reply into a validated [Result]. Internal for unit tests. */
    internal fun parseReply(reply: String): Result {
        val start = reply.indexOf('{')
        val end = reply.lastIndexOf('}')
        if (start < 0 || end <= start) throw Exception("Couldn't read the numbers from that photo. Try a sharper, straight-on shot.")
        val json = runCatching { JSONObject(reply.substring(start, end + 1)) }.getOrNull()
            ?: throw Exception("Couldn't read the numbers from that photo. Try a sharper, straight-on shot.")
        if (json.has("error")) throw Exception("The display wasn't readable. Try again with less glare, filling the frame.")
        val sys = json.optIntOrNull("systolic")
        val dia = json.optIntOrNull("diastolic")
        val pul = json.optIntOrNull("pulse")
        val problem = BpValidation.problem(sys, dia, pul)
        if (problem != null) throw Exception("The numbers read from the photo don't look right ($problem) Please enter them by hand.")
        val time = json.optString("time", "").trim().takeIf { Regex("^([01]?\\d|2[0-3]):[0-5]\\d$").matches(it) }
            ?.let { t -> val (h, m) = t.split(":"); "%02d:%s".format(h.toInt(), m) }
        return Result(sys!!, dia!!, pul?.takeIf { it in BpValidation.PULSE }, time)
    }

    private fun JSONObject.optIntOrNull(name: String): Int? {
        if (!has(name) || isNull(name)) return null
        val v = opt(name)
        return when (v) {
            is Number -> v.toInt()
            is String -> v.trim().toIntOrNull()
            else -> null
        }
    }

    /** Decode, honour EXIF rotation, downscale to [maxSide] px on the long side and re-encode as JPEG
     *  (which also drops every EXIF field, location included). Shared with the skincare selfie store. */
    internal fun loadJpeg(ctx: Context, uri: Uri, maxSide: Int = 1280, quality: Int = 85): ByteArray {
        val resolver = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // decodeStream returns null BY DESIGN with inJustDecodeBounds (it only fills `bounds`), so the
        // stream itself is what must be null-checked, not the decode result.
        val boundsStream = resolver.openInputStream(uri) ?: throw Exception("Couldn't open that photo.")
        boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw Exception("That file isn't a photo Boop can read. Try a JPEG or PNG from the camera.")
        }
        val longSide = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (longSide / (sample * 2) >= maxSide) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: throw Exception("Couldn't open that photo.")
        val rotation = runCatching {
            resolver.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        }.getOrDefault(0)
        var bmp: Bitmap = decoded
        if (rotation != 0) {
            val m = Matrix().apply { postRotate(rotation.toFloat()) }
            bmp = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
        }
        val scale = maxSide.toFloat() / maxOf(bmp.width, bmp.height)
        if (scale < 1f) {
            bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true)
        }
        return ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
            out.toByteArray()
        }
    }

    private fun callOpenAiCompatible(
        url: String,
        model: String,
        b64: String,
        key: String?,
        customHeader: CustomAiAuthHeader?,
        prompt: String,
    ): String {
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt))
            .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$b64")))
        val body = JSONObject()
            .put("model", model)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        val builder = Request.Builder().url(url).addHeader("Content-Type", "application/json")
            .post(body.toString().toRequestBody(JSON))
        if (!key.isNullOrBlank()) {
            when (customHeader) {
                CustomAiAuthHeader.X_API_KEY -> builder.addHeader("x-api-key", key)
                else -> builder.addHeader("Authorization", "Bearer $key")
            }
        }
        val text = execute(builder.build())
        return JSONObject(text).optJSONArray("choices")?.optJSONObject(0)
            ?.optJSONObject("message")?.optString("content").orEmpty()
    }

    private fun callAnthropic(provider: AiProvider, model: String, b64: String, key: String, prompt: String): String {
        val content = JSONArray()
            .put(JSONObject().put("type", "image").put("source", JSONObject()
                .put("type", "base64").put("media_type", "image/jpeg").put("data", b64)))
            .put(JSONObject().put("type", "text").put("text", prompt))
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 1024)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        val req = Request.Builder().url(provider.endpoint)
            .addHeader("x-api-key", key)
            .addHeader("anthropic-version", "2023-06-01")
            .addHeader("content-type", "application/json")
            .post(body.toString().toRequestBody(JSON))
            .build()
        val parts = JSONObject(execute(req)).optJSONArray("content") ?: return ""
        return buildString {
            for (i in 0 until parts.length()) append(parts.optJSONObject(i)?.optString("text").orEmpty())
        }
    }

    private fun callGemini(provider: AiProvider, model: String, b64: String, key: String, prompt: String): String {
        val parts = JSONArray()
            .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", b64)))
            .put(JSONObject().put("text", prompt))
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", JSONObject().put("temperature", 0.0).put("maxOutputTokens", 4096))
        val req = Request.Builder().url(GeminiRoute.url(provider.endpoint, model, key, stream = false))
            .addHeader("x-goog-api-key", key)
            .addHeader("content-type", "application/json")
            .post(body.toString().toRequestBody(JSON))
            .build()
        val out = JSONObject(execute(req)).optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts") ?: return ""
        return buildString {
            for (i in 0 until out.length()) append(out.optJSONObject(i)?.optString("text").orEmpty())
        }
    }

    private fun execute(request: Request): String {
        http.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (resp.code == 401 || resp.code == 403) throw Exception("Your AI key was rejected. Check it in Coach settings.")
            if (resp.code == 429) throw Exception("The AI provider is rate-limiting. Try again in a minute.")
            if (!resp.isSuccessful) {
                val detail = runCatching {
                    JSONObject(text).optJSONObject("error")?.optString("message")
                }.getOrNull()?.takeIf { it.isNotBlank() }
                throw Exception(
                    "The AI provider couldn't read the photo (HTTP ${resp.code})" +
                        (detail?.let { ": ${it.take(160)}" } ?: ".") +
                        " Your selected model may not accept images.",
                )
            }
            return text
        }
    }

    /** Same rule as the Coach: https anywhere, plain http only to a local/private address. */
    private fun guardCustomUrl(base: String) {
        val uri = runCatching { java.net.URI(base) }.getOrNull()
        val host = uri?.host
        val scheme = uri?.scheme?.lowercase()
        require(host != null && !scheme.isNullOrBlank()) { "Your Coach server URL isn't valid." }
        if (scheme == "https") return
        require(scheme == "http" && AiCoach.isPrivateLanOrLoopback(host)) {
            "Plain http:// is only allowed for a local server. Use https:// for \"$host\"."
        }
    }
}