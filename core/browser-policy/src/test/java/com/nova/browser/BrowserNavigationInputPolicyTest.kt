package com.nova.browser

import org.junit.Assert.assertEquals
import org.junit.Test

class BrowserNavigationInputPolicyTest {
    @Test fun searchSentinelUsesProviderTemplateAndUtf8Encoding() {
        assertEquals("https://search.example/?q=hello+world", BrowserNavigationInputPolicy.searchTarget("SEARCH:hello world", "https://search.example/?q="))
    }

    @Test fun resolvedNavigationUrlPassesThroughUnchanged() {
        assertEquals("https://example.com/path", BrowserNavigationInputPolicy.searchTarget("https://example.com/path", "https://search.example/?q="))
    }
}
