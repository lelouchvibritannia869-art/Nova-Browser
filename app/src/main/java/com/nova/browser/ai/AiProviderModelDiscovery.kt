package com.nova.browser.ai

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.io.Reader

/** Fetches a provider's live model catalog without silently changing the saved model. */
object AiProviderModelDiscovery {
    fun discover(provider: AiProvider, apiKey: CharArray, proxy: Proxy? = null): List<String> {
        require(apiKey.isNotEmpty()) { "Add the provider API key first." }
        val endpoint = when (provider) {
            AiProvider.GEMINI -> "https://generativelanguage.googleapis.com/v1beta/models?pageSize=100"
            AiProvider.CLAUDE -> "https://api.anthropic.com/v1/models?limit=100"
            else -> provider.endpoint.substringBeforeLast("/chat/completions") + "/models"
        }
        var connection: HttpURLConnection? = null
        try {
            val active = (if (proxy == null) URL(endpoint).openConnection() else URL(endpoint).openConnection(proxy)) as HttpURLConnection
            connection = active
            active.requestMethod = "GET"
            active.connectTimeout = CONNECT_TIMEOUT_MS
            active.readTimeout = READ_TIMEOUT_MS
            active.instanceFollowRedirects = false
            active.setRequestProperty("Accept", "application/json")
            when (provider.protocol) {
                AiProvider.Protocol.ANTHROPIC -> {
                    active.setRequestProperty("x-api-key", String(apiKey))
                    active.setRequestProperty("anthropic-version", "2023-06-01")
                }
                AiProvider.Protocol.GEMINI -> active.setRequestProperty("x-goog-api-key", String(apiKey))
                AiProvider.Protocol.OPENAI_COMPATIBLE -> active.setRequestProperty("Authorization", "Bearer ${String(apiKey)}")
            }
            val status = active.responseCode
            val body = (if (status in 200..299) active.inputStream else active.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use(::readBounded).orEmpty()
            require(status in 200..299) {
                "${provider.label} model discovery failed (HTTP $status). Saved model was not changed."
            }
            return parse(provider, body)
        } finally {
            apiKey.fill('\u0000')
            connection?.disconnect()
        }
    }

    /** Reads at most the configured catalog limit, rather than allocating an unbounded response first. */
    internal fun readBounded(reader: Reader): String {
        val result = StringBuilder()
        val buffer = CharArray(4_096)
        while (true) {
            val count = reader.read(buffer)
            if (count < 0) break
            require(result.length + count <= MAX_RESPONSE_CHARS) {
                "Provider model catalog is too large to process safely."
            }
            result.append(buffer, 0, count)
        }
        return result.toString()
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
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val MAX_RESPONSE_CHARS = 200_000
}
