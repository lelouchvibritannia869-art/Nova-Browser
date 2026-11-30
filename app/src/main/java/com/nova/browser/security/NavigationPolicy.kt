package com.nova.browser.security

import java.net.URI

enum class HandoffRejection { METHOD_NOT_GET, INVALID_URL, UNSUPPORTED_SCHEME, EMBEDDED_CREDENTIALS }
sealed interface HandoffResult {
    data class Allowed(val normalizedUrl: String) : HandoffResult
    data class Rejected(val reason: HandoffRejection) : HandoffResult
}

/** Defense-in-depth policy for transferring a top-level page between engines. */
object NavigationPolicy {
    fun validateHandoff(method: String, rawUrl: String): HandoffResult {
        if (!method.equals("GET", ignoreCase = true))
            return HandoffResult.Rejected(HandoffRejection.METHOD_NOT_GET)
        val uri = runCatching { URI(rawUrl).normalize() }.getOrNull()
            ?: return HandoffResult.Rejected(HandoffRejection.INVALID_URL)
        if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.host.isNullOrBlank())
            return HandoffResult.Rejected(HandoffRejection.UNSUPPORTED_SCHEME)
        if (uri.rawUserInfo != null)
            return HandoffResult.Rejected(HandoffRejection.EMBEDDED_CREDENTIALS)
        return HandoffResult.Allowed(uri.toASCIIString())
    }
}
