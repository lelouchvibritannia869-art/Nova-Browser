package com.nova.browser.data

import java.net.IDN
import java.net.URI

/** Canonical HTTPS-only origin shared by password storage and autofill matching. */
object VaultOrigin {
    fun normalize(value: String): String? = normalizeInternal(value, allowHttp = false)

    /** Compatibility path for authenticated restores of credentials saved by older HTTP-capable releases. */
    fun normalizeForRestore(value: String): String? = normalizeInternal(value, allowHttp = true)

    private fun normalizeInternal(value: String, allowHttp: Boolean): String? = runCatching {
        val uri = URI(value.trim())
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "https" && !(allowHttp && scheme == "http")) return null
        val authority = uri.rawAuthority ?: return null
        if ('@' in authority) return null

        val rawHost: String
        val port: Int
        if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            if (close <= 1) return null
            rawHost = authority.substring(0, close + 1).lowercase()
            val suffix = authority.substring(close + 1)
            port = when {
                suffix.isEmpty() -> -1
                suffix.startsWith(":") -> suffix.drop(1).toIntOrNull() ?: return null
                else -> return null
            }
            if (rawHost.count { it == ':' } < 2) return null
        } else {
            val colon = authority.lastIndexOf(':')
            val hostPart = if (colon >= 0) {
                if (authority.indexOf(':') != colon) return null
                val parsedPort = authority.substring(colon + 1).toIntOrNull() ?: return null
                port = parsedPort
                authority.substring(0, colon)
            } else {
                port = -1
                authority
            }
            if (hostPart.isBlank()) return null
            rawHost = IDN.toASCII(hostPart.removeSuffix(".").lowercase())
        }
        if (rawHost.isBlank() || port !in -1..65535 || port == 0) return null
        val isDefaultPort = port == -1 || (scheme == "https" && port == 443) || (scheme == "http" && port == 80)
        val effectivePort = if (isDefaultPort) "" else ":$port"
        "$scheme://$rawHost$effectivePort"
    }.getOrNull()
}
