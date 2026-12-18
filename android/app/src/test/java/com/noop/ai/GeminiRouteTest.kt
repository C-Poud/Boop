package com.noop.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiRouteTest {
    private val base = "https://generativelanguage.googleapis.com/v1beta/models"

    @Test
    fun aiStudioAizaKeyUsesGeminiApi() {
        val key = "AIzaTEST-not-a-real-key"
        assertEquals("$base/gemini-flash-latest:generateContent", GeminiRoute.url(base, "gemini-flash-latest", key, stream = false))
        assertEquals("$base/gemini-flash-latest:streamGenerateContent?alt=sse", GeminiRoute.url(base, "gemini-flash-latest", key, stream = true))
    }

    /** AI Studio's current `AQ.` keys must reach the Gemini API too, with the alias untouched. */
    @Test
    fun aqKeyAlsoUsesGeminiApiWithAliasUnchanged() {
        val key = "AQ.TEST-not-a-real-key"
        assertTrue(GeminiRoute.isAqKey(key))
        assertTrue(GeminiRoute.isAqKey("  $key  "))
        assertEquals("$base/gemini-flash-latest:streamGenerateContent?alt=sse", GeminiRoute.url(base, "gemini-flash-latest", key, stream = true))
        assertEquals("gemini-pro-latest", GeminiRoute.model("gemini-pro-latest", key))
        assertFalse(GeminiRoute.url(base, "gemini-flash-latest", key, stream = false).contains("aiplatform"))
    }

    @Test
    fun nullKeyIsNotAq() {
        assertFalse(GeminiRoute.isAqKey(null))
    }

    /** A typed display name or a pasted `models/` id was refused with "unexpected model name format". */
    @Test
    fun typedOrPrefixedModelNamesAreNormalised() {
        assertEquals("gemini-3.8-flash", GeminiRoute.model("Gemini 3.8 Flash", null))
        assertEquals("gemini-3.8-flash", GeminiRoute.model("  models/gemini-3.8-flash ", null))
        assertEquals("$base/gemini-3.8-flash:generateContent", GeminiRoute.url(base, "models/Gemini 3.8 Flash", null, stream = false))
        assertEquals("gemini-flash-latest", GeminiRoute.model("gemini-flash-latest", null))
    }

    @Test
    fun majorVersionOnlyForExplicitIds() {
        assertEquals(3, GeminiRoute.majorVersion("gemini-3.8-flash"))
        assertEquals(2, GeminiRoute.majorVersion("gemini-2.5-pro"))
        assertEquals(null, GeminiRoute.majorVersion("gemini-flash-latest"))
    }

    /** Gemini 3 thinks HIGH by default and the coach hung waiting; 2.5 and aliases must not get the field. */
    @Test
    fun lowThinkingOnlyForGemini3AndUp() {
        val g3 = GeminiRoute.generationConfig("gemini-3.8-flash")
        assertEquals("low", g3.getJSONObject("thinkingConfig").getString("thinkingLevel"))
        assertEquals(4096, g3.getInt("maxOutputTokens"))
        assertFalse(GeminiRoute.generationConfig("gemini-2.5-flash").has("thinkingConfig"))
        assertFalse(GeminiRoute.generationConfig("gemini-flash-latest").has("thinkingConfig"))
        assertEquals(0.6, GeminiRoute.generationConfig("gemini-flash-latest").getDouble("temperature"), 0.0)
    }

    @Test
    fun overloadIsRetriedButKeyAndQuotaErrorsAreNot() {
        assertTrue(GeminiRoute.isRetryable(503))
        assertTrue(GeminiRoute.isRetryable(500))
        assertFalse(GeminiRoute.isRetryable(429))
        assertFalse(GeminiRoute.isRetryable(400))
        assertFalse(GeminiRoute.isRetryable(403))
        assertEquals(2_000L, GeminiRoute.retryDelayMs(1))
        assertEquals(5_000L, GeminiRoute.retryDelayMs(2))
    }
}