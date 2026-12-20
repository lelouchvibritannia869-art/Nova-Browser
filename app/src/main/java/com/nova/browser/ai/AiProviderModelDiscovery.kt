package com.nova.browser.ai

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL

/** Fetches a provider's live model catalog without silently changing the saved model. */
object AiProviderModelDiscovery {
    fun discover(provider: AiProvider, apiKey: CharArray, proxy: Proxy? = null): List<String> {
        require(apiKey.isNotEmpty()) { "Add the provider API key first." }
        val endpoint = when (provider) {
            AiProvider.GEMINI -> "https://generativelanguage.googleapis.com/v1beta/models?pageSize=100"
            AiProvider.CLAUDE -> "https://api.anthropic.com/v1/models?limit=100"
            else -> provider.endpoint.substringBeforeLast("/chat/completions") + "/models"
        }
        val connection = (if (proxy == null) URL(endpoint).openConnection() else URL(endpoint).openConnection(proxy)) as HttpURLConnection
        try {
            connection.requestMethod = "GET"; connection.connectTimeout = 10_000; connection.readTimeout = 15_000
            connection.instanceFollowRedirects = false; connection.setRequestProperty("Accept", "application/json")
            when (provider.protocol) {
                AiProvider.Protocol.ANTHROPIC -> { connection.setRequestProperty("x-api-key", String(apiKey)); connection.setRequestProperty("anthropic-version", "2023-06-01") }
                AiProvider.Protocol.GEMINI -> connection.setRequestProperty("x-goog-api-key", String(apiKey))
                AiProvider.Protocol.OPENAI_COMPATIBLE -> connection.setRequestProperty("Authorization", "Bearer ${String(apiKey)}")
            }
            val status = connection.responseCode
            val body = (if (status in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText().take(200_000) }.orEmpty()
            require(status in 200..299) { "${provider.label} model discovery failed (HTTP $status). Saved model was not changed." }
            return parse(provider, body)
        } finally { apiKey.fill('\u0000'); connection.disconnect() }
    }
    internal fun parse(provider: AiProvider, body: String): List<String> {
        val root = JSONObject(body)
        val values = (if (provider == AiProvider.GEMINI) root.optJSONArray("models") else root.optJSONArray("data"))
            ?: throw IllegalArgumentException("Provider returned an unsupported model catalog.")
        val ids = linkedSetOf<String>()
        for (i in 0 until values.length()) {
            val item = values.optJSONObject(i) ?: continue
            val id = (if (provider == AiProvider.GEMINI) item.optString("name").removePrefix("models/") else item.optString("id")).trim()
            val methods = item.optJSONArray("supportedGenerationMethods")
            val generative = methods == null || (0 until methods.length()).any { methods.optString(it) == "generateContent" }
            val excluded = listOf("embedding", "whisper", "tts", "dall-e", "moderation", "realtime").any { id.contains(it, true) }
            if (generative && !excluded && id.matches(Regex("[A-Za-z0-9][A-Za-z0-9._:/-]{0,119}"))) ids += id
        }
        require(ids.isNotEmpty()) { "Provider returned no usable chat models." }
        return ids.sorted()
    }
}
