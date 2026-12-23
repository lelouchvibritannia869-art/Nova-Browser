package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GuestTorSiteKeyTest {
    @Test fun registrableDomainsUsePublicSuffixRules() {
        assertEquals("example.com", GuestTorSiteKey.fromUri("https://www.example.com/path"))
        assertEquals("example.co.uk", GuestTorSiteKey.fromUri("https://shop.example.co.uk"))
        assertEquals("example.blogspot.com", GuestTorSiteKey.fromUri("https://a.example.blogspot.com"))
    }

    @Test fun internationalDomainsAreCanonicalized() {
        assertEquals("xn--bcher-kva.de", GuestTorSiteKey.fromUri("https://bücher.de"))
    }

    @Test fun blobUrlsRetainTheirCreatorOriginSiteKey() {
        assertEquals("example.com", GuestTorSiteKey.fromUri("blob:https://www.example.com/3f2a-blob-id"))
    }

    @Test fun ipAndOnionHostsRemainDistinctSiteKeys() {
        assertEquals("192.0.2.10", GuestTorSiteKey.fromUri("https://192.0.2.10"))
        assertEquals("abcdefghijklmnop.onion", GuestTorSiteKey.fromUri("http://abcdefghijklmnop.onion"))
        assertEquals("2001:db8::1", GuestTorSiteKey.fromUri("https://[2001:db8::1]/"))
    }

    @Test fun nonWebAndHostlessUrisHaveNoSiteKey() {
        assertNull(GuestTorSiteKey.fromUri("data:text/plain,hello"))
        assertNull(GuestTorSiteKey.fromUri("about:blank"))
        assertNull(GuestTorSiteKey.fromUri("https:///missing-host"))
    }
}
