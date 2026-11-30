package com.nova.browser.data

import java.net.URI
import java.util.Locale

/** URL rules shared by local and synchronized navigation history. */
object NavigationHistoryPolicy {
    fun normalizeUrl(value: String): String? {
        val uri = runCatching { URI(value.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme !in setOf("http", "https") || uri.host.isNullOrBlank() || uri.userInfo != null) return null
        val ascii = uri.toASCIIString().substringBefore('#')
        val colon = ascii.indexOf(':')
        return (scheme + ascii.substring(colon)).takeIf { it.isNotBlank() }
    }
}
