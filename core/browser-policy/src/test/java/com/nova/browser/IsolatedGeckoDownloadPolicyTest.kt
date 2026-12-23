package com.nova.browser

import org.junit.Assert.assertEquals
import org.junit.Test

class IsolatedGeckoDownloadPolicyTest {
    @Test fun downloadLimitsRemainExplicit() {
        assertEquals(250L * 1024L * 1024L, IsolatedGeckoDownloadPolicy.MAX_DOWNLOAD_BYTES)
        assertEquals(5, IsolatedGeckoDownloadPolicy.MAX_REDIRECTS)
    }

    @Test fun displayNamesAreSafeAndBounded() {
        assertEquals("report_final.pdf", IsolatedGeckoDownloadPolicy.sanitizeDisplayName("report final.pdf"))
        assertEquals("___", IsolatedGeckoDownloadPolicy.sanitizeDisplayName("///"))
        assertEquals("download", IsolatedGeckoDownloadPolicy.sanitizeDisplayName(""))
        assertEquals(120, IsolatedGeckoDownloadPolicy.sanitizeDisplayName("a".repeat(200)).length)
    }
}
