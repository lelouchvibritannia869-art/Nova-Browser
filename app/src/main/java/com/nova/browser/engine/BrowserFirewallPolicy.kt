package com.nova.browser.engine

import com.nova.browser.data.FirewallDomainRule
import com.nova.browser.data.FirewallRuleAction
import java.net.URI
import java.net.IDN

/** Deterministic browser-request policy. This is not an Android-wide packet firewall. */
object BrowserFirewallPolicy {
    fun shouldBlock(
        url: String,
        rules: List<FirewallDomainRule>,
        policyAvailable: Boolean = true
    ): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(java.util.Locale.ROOT)
        if (scheme != "http" && scheme != "https") return false
        // If the first policy load failed, do not silently treat a missing rule set as allow-all.
        if (!policyAvailable) return true
        val rawHost = uri.host ?: return false
        val host = com.nova.browser.data.FirewallRuleRepository.normalizeDomain(rawHost) ?: return false
        val matching = rules.asSequence()
            .filter { host == it.host || host.endsWith(".${it.host}") }
            .maxByOrNull { it.host.length }
            ?: return false
        return matching.action == FirewallRuleAction.BLOCK
    }
    /**
     * java.net.URI rejects underscore labels in URI.host, although browsers accept
     * such request hosts. Parse the authority conservatively and allow underscores
     * only in request labels; user-entered rules remain strict IDN hostnames.
     */
    private fun requestHost(uri: URI): String? {
        val authority = uri.rawAuthority ?: return null
        val hostPort = authority.substringAfterLast('@')
        if (hostPort.startsWith("[")) return null
        val colonCount = hostPort.count { it == ':' }
        val rawHost = when (colonCount) {
            0 -> hostPort
            1 -> {
                val port = hostPort.substringAfterLast(':')
                if (port.isEmpty() || port.any { !it.isDigit() }) return null
                hostPort.substringBeforeLast(':')
            }
            else -> return null
        }.removeSuffix(".")
        if (rawHost.isBlank() || rawHost.length > 253) return null
        val asciiLabels = rawHost.split('.').map { label ->
            if (label.isBlank() || label.length > 63) return null
            if (label.contains('_')) {
                if (label.startsWith('-') || label.endsWith('-') ||
                    label.any { !(it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_') }
                ) return null
                label.lowercase(java.util.Locale.ROOT)
            } else {
                runCatching { IDN.toASCII(label, IDN.USE_STD3_ASCII_RULES).lowercase(java.util.Locale.ROOT) }
                    .getOrNull() ?: return null
            }
        }
        return asciiLabels.joinToString(".").takeIf { it.length <= 253 }
    }

}
