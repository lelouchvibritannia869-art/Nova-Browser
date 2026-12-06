package com.nova.browser.ai

import java.io.IOException

data class AiUsage(val inputTokens: Int?, val outputTokens: Int?, val totalTokens: Int?) {
    fun summary(): String? {
        val input = inputTokens?.takeIf { it >= 0 }
        val output = outputTokens?.takeIf { it >= 0 }
        val total = totalTokens?.takeIf { it >= 0 } ?: if (input != null && output != null) input + output else null
        if (input == null && output == null && total == null) return null
        return buildList {
            if (input != null) add("$input in")
            if (output != null) add("$output out")
            if (total != null && (input == null || output == null)) add("$total total")
        }.joinToString(" · ")
    }
}

data class AiCompletionResult(val answer: String, val usage: AiUsage?)

enum class AiFailureKind { AUTHENTICATION, RATE_LIMIT, INVALID_REQUEST, PROVIDER_UNAVAILABLE, NETWORK, INVALID_RESPONSE, UNKNOWN }

class AiProviderException(
    val kind: AiFailureKind,
    val retryable: Boolean,
    val retryAfterSeconds: Long? = null,
    message: String
) : IOException(message) {
    companion object {
        fun fromHttp(
            provider: String,
            status: Int,
            retryAfter: String?,
            detail: String?,
            reason: String? = null
        ): AiProviderException {
            val waitSeconds = retryAfter?.trim()?.toLongOrNull()?.coerceIn(1, 86_400)
            val safeDetail = detail.orEmpty().replace(Regex("[\\r\\n\\t]+"), " ").trim().take(180)
            return when {
                status == 401 || status == 403 || (status == 400 && reason.equals("API_KEY_INVALID", ignoreCase = true)) -> AiProviderException(
                    AiFailureKind.AUTHENTICATION, false,
                    message = "$provider rejected this API key or its permissions. Replace the saved key and try again."
                )
                status == 429 -> AiProviderException(
                    AiFailureKind.RATE_LIMIT, true, waitSeconds,
                    "$provider rate limit reached. " + (waitSeconds?.let { "Try again in about $it seconds." } ?: "Wait briefly, then retry.")
                )
                status == 400 || status == 404 || status == 422 -> AiProviderException(
                    AiFailureKind.INVALID_REQUEST, false,
                    message = "$provider rejected the model or request" + (safeDetail.takeIf { it.isNotBlank() }?.let { ": $it" } ?: "")
                )
                status in 500..599 -> AiProviderException(
                    AiFailureKind.PROVIDER_UNAVAILABLE, true,
                    message = "$provider is temporarily unavailable (HTTP $status). You can retry or switch providers."
                )
                else -> AiProviderException(
                    AiFailureKind.UNKNOWN, false,
                    message = "$provider request failed (HTTP $status). Check the provider settings and try again."
                )
            }
        }

        fun fromNetwork(provider: String, cause: Throwable): AiProviderException = AiProviderException(
            AiFailureKind.NETWORK, true,
            message = when (cause) {
                is java.net.SocketTimeoutException -> "$provider took too long to respond. Check your connection and retry."
                is java.net.UnknownHostException -> "Could not reach $provider. Check your internet connection and retry."
                else -> "Could not connect to $provider. Check your connection and retry."
            }
        )
    }
}
