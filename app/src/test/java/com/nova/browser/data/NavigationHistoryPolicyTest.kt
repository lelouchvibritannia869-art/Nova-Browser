package com.nova.browser.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavigationHistoryPolicyTest {
    @Test fun acceptsHttpAndHttpsAndRemovesFragments() {
        assertEquals("https://example.com/path?q=1", NavigationHistoryPolicy.normalizeUrl("https://example.com/path?q=1#section"))
        assertEquals("http://example.com/", NavigationHistoryPolicy.normalizeUrl("HTTP://example.com/"))
    }

    @Test fun acceptsPreviouslySupportedCharactersAndHostNames() {
        assertEquals("https://example.com/a?x=1|2", NavigationHistoryPolicy.normalizeUrl("https://example.com/a?x=1|2"))
        assertEquals("https://my_host.example/", NavigationHistoryPolicy.normalizeUrl("https://my_host.example/"))
        assertEquals("https://bücher.de/", NavigationHistoryPolicy.normalizeUrl("https://bücher.de/"))
    }

    @Test fun rejectsNonWebAndCredentialBearingUrls() {
        assertNull(NavigationHistoryPolicy.normalizeUrl("javascript:alert(1)"))
        assertNull(NavigationHistoryPolicy.normalizeUrl("file:///etc/passwd"))
        assertNull(NavigationHistoryPolicy.normalizeUrl("https://user:pass@example.com/"))
        assertNull(NavigationHistoryPolicy.normalizeUrl("https:///missing-host"))
    }
}
