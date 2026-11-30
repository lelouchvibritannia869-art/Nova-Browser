package com.nova.browser.data

import java.net.IDN
import java.net.URI

/** Canonical HTTP(S) origin shared by password storage and autofill matching. */
object VaultOrigin {
    fun normalize(value: String): String? = runCatching {
        val uri = URI(value.trim())
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme !in setOf("http", "https") || uri.rawUserInfo != null) return null
        val rawHost = uri.host?.lowercase()?.removeSuffix(".") ?: return null
        if (rawHost.isBlank()) return null
        val host = if (rawHost.contains(':')) rawHost else IDN.toASCII(rawHost)
        val port = uri.port
        if (port !in -1..65535 || port == 0) return null
        val effectivePort = when {
            port == -1 -> ""
            scheme == "https" && port == 443 -> ""
            scheme == "http" && port == 80 -> ""
            else -> ":$port"
        }
        "$scheme://$host$effectivePort"
    }.getOrNull()
}
