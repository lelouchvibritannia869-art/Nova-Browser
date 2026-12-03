package com.nova.browser.engine

import com.nova.browser.data.FirewallDomainRule
import com.nova.browser.data.FirewallRuleAction
import java.net.URI

/** Deterministic browser-request policy. This is not an Android-wide packet firewall. */
object BrowserFirewallPolicy {
    fun shouldBlock(url: String, rules: List<FirewallDomainRule>): Boolean {
        val rawHost = runCatching { URI(url).host }.getOrNull() ?: return false
        val host = com.nova.browser.data.FirewallRuleRepository.normalizeDomain(rawHost) ?: return false
        val scheme = runCatching { URI(url).scheme?.lowercase(java.util.Locale.ROOT) }.getOrNull()
        if (scheme != "http" && scheme != "https") return false
        val matching = rules.asSequence()
            .filter { host == it.host || host.endsWith(".${it.host}") }
            .maxByOrNull { it.host.length }
            ?: return false
        return matching.action == FirewallRuleAction.BLOCK
    }
}
