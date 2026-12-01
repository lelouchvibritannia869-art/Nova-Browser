package com.nova.browser.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationHistoryPolicyTest {
    @Test fun acceptsPipeInQueryAndEncodesIt() {
        assertEquals("https://example.com/a?x=1%7C2", NavigationHistoryPolicy.normalizeUrl("https://example.com/a?x=1|2"))
    }

    @Test fun acceptsUnderscoreInHost() {
        assertEquals("https://my_host.example/", NavigationHistoryPolicy.normalizeUrl("https://my_host.example/"))
    }

    @Test fun convertsInternationalHostToAscii() {
        assertEquals("https://xn--bcher-kva.de/", NavigationHistoryPolicy.normalizeUrl("https://bücher.de/"))
    }

    @Test fun encodesSpacesAndUnsafePathCharacters() {
        assertEquals("https://example.com/a%20b?q=x%20y", NavigationHistoryPolicy.normalizeUrl("https://example.com/a b?q=x y"))
    }
    @Test fun encodesBracketedQueryKeys() {
        assertEquals("https://example.com/?filter%5B%5D=x", NavigationHistoryPolicy.normalizeUrl("https://example.com/?filter[]=x"))
    }

    @Test fun normalizesDecomposedInternationalHostnames() {
        assertEquals("https://xn--bcher-kva.de/", NavigationHistoryPolicy.normalizeUrl("https://bu\u0308cher.de/"))
    }

    @Test fun encodesSupplementaryUnicodeCodePointsAsTheirUtf8Bytes() {
        assertEquals("https://example.com/%F0%9F%98%80", NavigationHistoryPolicy.normalizeUrl("https://example.com/😀"))
        assertEquals("https://example.com/%F0%9F%98%81", NavigationHistoryPolicy.normalizeUrl("https://example.com/😁"))
    }

    @Test fun rejectsMalformedUnpairedSurrogates() {
        assertNull(NavigationHistoryPolicy.normalizeUrl("https://example.com/\uD83D"))
    }

    @Test fun rejectsUserInfo() {
        assertNull(NavigationHistoryPolicy.normalizeUrl("https://alice:secret@example.com/"))
    }

    @Test fun rejectsNonHttpSchemesAndMissingHosts() {
        assertNull(NavigationHistoryPolicy.normalizeUrl("javascript:alert(1)"))
        assertNull(NavigationHistoryPolicy.normalizeUrl("https:///path"))
        assertNull(NavigationHistoryPolicy.normalizeUrl("   "))
    }
}
