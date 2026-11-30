package com.nova.browser.data

import java.net.URL
import java.util.Locale

/** URL rules shared by local and synchronized navigation history. */
object NavigationHistoryPolicy {
    fun normalizeUrl(value: String): String? {
        val parsed = runCatching { URL(value.trim()) }.getOrNull() ?: return null
        val scheme = parsed.protocol.lowercase(Locale.ROOT)
        if (scheme !in setOf("http", "https") || parsed.host.isNullOrBlank() || parsed.userInfo != null) return null
        val external = parsed.toExternalForm()
        val colon = external.indexOf(':')
        if (colon <= 0) return null
        return (scheme + external.substring(colon)).substringBefore('#').takeIf { it.isNotBlank() }
    }
}
