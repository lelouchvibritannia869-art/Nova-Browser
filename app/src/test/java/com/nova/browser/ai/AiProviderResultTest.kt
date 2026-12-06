package com.nova.browser.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProviderResultTest {
    @Test
    fun usageSummaryShowsOnlyCountersActuallyReturned() {
        assertEquals("120 in · 45 out", AiUsage(120, 45, 165).summary())
        assertEquals("80 in · 20 out", AiUsage(80, 20, 100).summary())
        assertEquals("33 total", AiUsage(null, null, 33).summary())
        assertNull(AiUsage(null, null, null).summary())
    }

    @Test
    fun authenticationErrorsAreActionableButNotAutomaticallyRetryable() {
        val error = AiProviderException.fromHttp("Perplexity", 401, null, "invalid key")
        assertEquals(AiFailureKind.AUTHENTICATION, error.kind)
        assertFalse(error.retryable)
        assertTrue(error.message!!.contains("Replace the saved key"))
    }

    @Test
    fun geminiInvalidKeyReasonOverridesGenericInvalidArgumentStatus() {
        val reason = AiProviderClient.parseErrorReason(
            JSONObject("""{"status":"INVALID_ARGUMENT","details":[{"reason":"API_KEY_INVALID"}]}""")
        )
        assertEquals("API_KEY_INVALID", reason)
        val error = AiProviderException.fromHttp("Gemini", 400, null, null, reason)
        assertEquals(AiFailureKind.AUTHENTICATION, error.kind)
        assertFalse(error.retryable)
    }

    @Test
    fun rateLimitErrorPreservesRetryAfterWithoutRetryingAutomatically() {
        val error = AiProviderException.fromHttp("ChatGPT", 429, "30", null)
        assertEquals(AiFailureKind.RATE_LIMIT, error.kind)
        assertTrue(error.retryable)
        assertEquals(30L, error.retryAfterSeconds)
        assertTrue(error.message!!.contains("30 seconds"))
    }

    @Test
    fun transientProviderAndNetworkErrorsCanBeRetried() {
        assertTrue(AiProviderException.fromHttp("Claude", 503, null, null).retryable)
        assertTrue(AiProviderException.fromNetwork("Gemini", java.net.SocketTimeoutException()).retryable)
    }

    @Test
    fun invalidModelErrorsDoNotOfferBlindRetry() {
        val error = AiProviderException.fromHttp("Grok", 404, null, "model not found")
        assertEquals(AiFailureKind.INVALID_REQUEST, error.kind)
        assertFalse(error.retryable)
        assertTrue(error.message!!.contains("model not found"))
    }
}
