package com.noop.ai

import org.json.JSONObject

/**
 * Where a Gemini request goes, and how it is shaped.
 *
 * Every Gemini key goes to the Gemini API (generativelanguage.googleapis.com). Google AI Studio now
 * issues `AQ.…` keys as its standard key format (replacing `AIza…`), and they are accepted there in
 * the `x-goog-api-key` header. An earlier build sent `AQ.` keys to Vertex AI express mode with concrete
 * `gemini-2.5-*` ids; that broke AI Studio keys, and Vertex retired the 2.5 models in October 2026, so
 * that route is gone. The `-latest` aliases are kept so the Gemini API keeps resolving them to a
 * currently served model.
 */
internal object GeminiRoute {
    /** True for the `AQ.` key format. Kept for diagnostics only; it no longer changes the route. */
    fun isAqKey(key: String?): Boolean = key?.trim()?.startsWith("AQ.") == true

    /**
     * The model id to send. The wearer's chosen id, normalised to the form the API accepts: a typed
     * "Gemini 3.8 Flash" or a pasted "models/gemini-3.8-flash" was refused with HTTP 400 "unexpected
     * model name format", which read as the coach being broken.
     */
    @Suppress("UNUSED_PARAMETER")
    fun model(model: String, key: String?): String =
        model.trim().removePrefix("models/").trim().lowercase().replace(Regex("\\s+"), "-")

    /** Full generate URL. Built as a literal string so the `:` before the action is never encoded. */
    fun url(geminiApiBase: String, model: String, key: String?, stream: Boolean): String {
        val action = if (stream) ":streamGenerateContent?alt=sse" else ":generateContent"
        return "$geminiApiBase/${model(model, key)}$action"
    }

    /**
     * The major version in an explicit id (`gemini-3.8-flash` → 3), or null for an alias such as
     * `gemini-flash-latest`, whose generation the API decides.
     */
    fun majorVersion(model: String): Int? =
        Regex("^gemini-(\\d+)").find(model(model, null))?.groupValues?.get(1)?.toIntOrNull()

    /**
     * `generationConfig` for a coach turn. Gemini 3 models think at a HIGH level by default: on a
     * coach prompt carrying weeks of metrics that took minutes before the first byte, past the read
     * timeout, so the coach looked as if it hung. Asking for LOW thinking keeps answers coming in
     * seconds. Only sent to an explicit 3.x+ id: a 2.5 model refuses `thinkingLevel`, and an alias
     * may resolve to either generation, so it is left on the server default.
     * maxOutputTokens stays 4096: thinking tokens count against it.
     */
    fun generationConfig(model: String): JSONObject {
        val config = JSONObject().put("temperature", 0.6).put("maxOutputTokens", 4096)
        if ((majorVersion(model) ?: 0) >= 3) {
            config.put("thinkingConfig", JSONObject().put("thinkingLevel", "low"))
        }
        return config
    }

    /** HTTP statuses worth one more try: Google's overload (503 "high demand") and passing 5xx. */
    fun isRetryable(code: Int): Boolean = code == 500 || code == 502 || code == 503 || code == 504

    /** Delay before retry [attempt] (1-based). Short: the wearer is watching a spinner. */
    fun retryDelayMs(attempt: Int): Long = if (attempt <= 1) 2_000L else 5_000L

    /** Total tries for one coach turn, the first included. */
    const val MAX_ATTEMPTS = 3

    /** Read timeout for Gemini calls. A thinking model sends nothing until it has thought. */
    const val READ_TIMEOUT_SECONDS = 180L
}
