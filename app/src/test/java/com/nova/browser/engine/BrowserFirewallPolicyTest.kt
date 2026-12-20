package com.nova.browser.engine

import com.nova.browser.data.FirewallDomainRule
import com.nova.browser.data.FirewallRuleAction
import com.nova.browser.data.FirewallRuleRepository
import org.junit.Assert.assertEquals
import org.junit.Test

class BrowserFirewallPolicyTest {
    @Test fun blockRuleMatchesExactHostAndSubdomains() {
        val rules = listOf(FirewallDomainRule("tracker.example", FirewallRuleAction.BLOCK))
        assertEquals(true, BrowserFirewallPolicy.shouldBlock("https://tracker.example/pixel", rules))
        assertEquals(true, BrowserFirewallPolicy.shouldBlock("https://img.tracker.example/pixel", rules))
        assertEquals(false, BrowserFirewallPolicy.shouldBlock("https://nottracker.example/pixel", rules))
    }

    @Test fun mostSpecificRuleWinsForExplicitSiteException() {
        val rules = listOf(
            FirewallDomainRule("example.test", FirewallRuleAction.BLOCK),
            FirewallDomainRule("media.example.test", FirewallRuleAction.ALLOW)
        )
        assertEquals(true, BrowserFirewallPolicy.shouldBlock("https://example.test/", rules))
        assertEquals(false, BrowserFirewallPolicy.shouldBlock("https://media.example.test/video", rules))
        assertEquals(false, BrowserFirewallPolicy.shouldBlock("https://cdn.media.example.test/video", rules))
    }

    @Test fun allowRuleOverridesParentBlockForItsSubtree() {
        val rules = listOf(
            FirewallDomainRule("example.test", FirewallRuleAction.BLOCK),
            FirewallDomainRule("trusted.example.test", FirewallRuleAction.ALLOW)
        )
        assertEquals(false, BrowserFirewallPolicy.shouldBlock("https://trusted.example.test/", rules))
        assertEquals(false, BrowserFirewallPolicy.shouldBlock("https://img.trusted.example.test/", rules))
    }

    @Test fun hostnameInputIsNormalizedAndUnsafeFormsAreRejected() {
        assertEquals("example.com", FirewallRuleRepository.normalizeDomain(" EXAMPLE.COM. "))
        assertEquals("xn--bcher-kva.de", FirewallRuleRepository.normalizeDomain("bücher.de"))
        assertEquals(null, FirewallRuleRepository.normalizeDomain("https://example.com"))
        assertEquals(null, FirewallRuleRepository.normalizeDomain("example.com:443"))
        assertEquals(null, FirewallRuleRepository.normalizeDomain("*.example.com"))
        assertEquals(null, FirewallRuleRepository.normalizeDomain("example.com.."))
        assertEquals(null, FirewallRuleRepository.normalizeDomain("user@example.com"))
    }

    @Test fun unavailableInitialPolicyFailsClosedForHttpButNotLocalPages() {
        assertEquals(true, BrowserFirewallPolicy.shouldBlock("https://example.test/", emptyList(), policyAvailable = false))
        assertEquals(false, BrowserFirewallPolicy.shouldBlock("data:text/plain,hello", emptyList(), policyAvailable = false))
    }

    @Test fun underscoreRequestSubdomainsStillMatchParentBlockRules() {
        val rules = listOf(FirewallDomainRule("example.test", FirewallRuleAction.BLOCK))
        assertEquals(true, BrowserFirewallPolicy.shouldBlock("https://ads_sink.example.test/pixel", rules))
        assertEquals(true, BrowserFirewallPolicy.shouldBlock("https://ads_sink.example.test:8443/pixel", rules))
        assertEquals(false, BrowserFirewallPolicy.shouldBlock("https://ads_sink.example.test.evil/", rules))
    }

    @Test fun nonHttpUrlsAreNotDomainFiltered() {
        val rules = listOf(FirewallDomainRule("example.test", FirewallRuleAction.BLOCK))
        assertEquals(false, BrowserFirewallPolicy.shouldBlock("data:text/plain,hello", rules))
        assertEquals(false, BrowserFirewallPolicy.shouldBlock("file:///tmp/page.html", rules))
    }
}
