package com.nova.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IsolatedGeckoHomeNavigationPolicyTest {
    private val generatedHome = "data:text/html;base64,bm92YS1ob21l"

    @Test
    fun generatedNovaHomeIsAllowedForDefaultHomeSettings() {
        assertTrue(IsolatedGeckoHomeNavigationPolicy.isGeneratedHome("", generatedHome, generatedHome))
        assertTrue(IsolatedGeckoHomeNavigationPolicy.isGeneratedHome("nova://home", generatedHome, generatedHome))
        assertTrue(IsolatedGeckoHomeNavigationPolicy.isGeneratedHome("about:home", generatedHome, generatedHome))
    }

    @Test
    fun customHomeAndOtherDataDocumentsAreNotExempt() {
        assertFalse(IsolatedGeckoHomeNavigationPolicy.isGeneratedHome("https://example.com", generatedHome, generatedHome))
        assertFalse(IsolatedGeckoHomeNavigationPolicy.isGeneratedHome("", "data:text/html,attacker", generatedHome))
    }
}
