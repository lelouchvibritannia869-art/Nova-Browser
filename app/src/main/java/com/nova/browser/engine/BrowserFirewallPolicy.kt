package com.nova.browser.engine

import com.nova.browser.data.FirewallDomainRule
import com.nova.browser.data.FirewallRuleAction
import java.net.URI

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
}
