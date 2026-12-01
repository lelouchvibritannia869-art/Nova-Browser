package com.nova.browser.data

import java.net.IDN
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Locale

/** URL admission and canonical comparison rules shared by local and synchronized history. */
object NavigationHistoryPolicy {
    private val schemePattern = Regex("^(https?)://", RegexOption.IGNORE_CASE)
    private const val SUFFIX_ALLOWED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~:/?#@!$&'()*+,;=%"

    fun normalizeUrl(value: String): String? {
        val input = value.trim()
        if (input.isEmpty() || hasUnpairedSurrogate(input)) return null
        val match = schemePattern.find(input) ?: return null
        val scheme = match.groupValues[1].lowercase(Locale.ROOT)
        val remainder = input.substring(match.range.last + 1)
        val authorityEnd = remainder.indexOfAny(charArrayOf('/', '?', '#')).let { if (it < 0) remainder.length else it }
        val authority = remainder.substring(0, authorityEnd)
        if (authority.isBlank() || authority.contains('@')) return null
        val normalizedAuthority = normalizeAuthority(authority) ?: return null
        val suffix = remainder.substring(authorityEnd).substringBefore('#')
        val encodedSuffix = encodeSuffix(suffix)
        val normalized = "$scheme://$normalizedAuthority$encodedSuffix"
        return runCatching { URI(normalized) }.getOrNull()?.let { normalized }
    }

    private fun normalizeAuthority(authority: String): String? {
        val host: String
        val port: Int
        val normalizedHost: String
        if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            if (close <= 1) return null
            host = authority.substring(1, close)
            if (!host.contains(':') || host.any { it.isWhitespace() || it !in "0123456789abcdefABCDEF:." }) return null
            val remainder = authority.substring(close + 1)
            port = when {
                remainder.isEmpty() -> -1
                remainder.startsWith(":") -> remainder.drop(1).toIntOrNull() ?: return null
                else -> return null
            }
            normalizedHost = "[${host.lowercase(Locale.ROOT)}]"
        } else {
            val colon = authority.lastIndexOf(':')
            val rawHost = if (colon >= 0) {
                if (authority.indexOf(':') != colon) return null
                rawHostBeforePort(authority, colon).also { }
            } else authority
            port = if (colon >= 0) authority.substring(colon + 1).toIntOrNull() ?: return null else -1
            host = rawHost
            if (host.isBlank() || host.any { it.isWhitespace() }) return null
            // IDN.toASCII performs Unicode normalization (including decomposed accents).
            // Validate the normalized ASCII output, while retaining the existing underscore allowance.
            val ascii = runCatching { IDN.toASCII(host) }.getOrNull() ?: return null
            if (ascii.isBlank() || ascii.any { !(it.isLetterOrDigit() || it in ".-_") }) return null
            normalizedHost = ascii.lowercase(Locale.ROOT)
        }
        if (port !in -1..65535) return null
        return normalizedHost + if (port >= 0) ":$port" else ""
    }

    private fun rawHostBeforePort(authority: String, colon: Int): String = authority.substring(0, colon)

    private fun encodeSuffix(value: String): String {
        val output = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val character = value[index]
            if (character == '%' && index + 2 < value.length &&
                value[index + 1].isHexDigit() && value[index + 2].isHexDigit()) {
                output.append('%').append(value[index + 1].uppercaseChar()).append(value[index + 2].uppercaseChar())
                index += 3
            } else if (character in SUFFIX_ALLOWED) {
                output.append(character)
                index++
            } else {
                val codePoint = value.codePointAt(index)
                String(Character.toChars(codePoint)).toByteArray(StandardCharsets.UTF_8).forEach { byte ->
                    output.append("%${(byte.toInt() and 0xff).toString(16).uppercase().padStart(2, '0')}")
                }
                index += Character.charCount(codePoint)
            }
        }
        return output.toString()
    }

    private fun hasUnpairedSurrogate(value: String): Boolean {
        var index = 0
        while (index < value.length) {
            val character = value[index]
            if (Character.isHighSurrogate(character)) {
                if (index + 1 >= value.length || !Character.isLowSurrogate(value[index + 1])) return true
                index += 2
            } else {
                if (Character.isLowSurrogate(character)) return true
                index++
            }
        }
        return false
    }

    private fun Char.isHexDigit(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
}
