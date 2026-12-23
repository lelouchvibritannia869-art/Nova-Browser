package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CefriumDownloadPolicyTest {
    @Test
    fun allowsDownloadsOnlyOutsideTorAndWhileEngineIsActive() {
        assertTrue(CefriumDownloadPolicy.isAllowed(BrowserNetworkRoute.DIRECT, isShuttingDown = false))
        assertFalse(CefriumDownloadPolicy.isAllowed(BrowserNetworkRoute.TOR, isShuttingDown = false))
        assertFalse(CefriumDownloadPolicy.isAllowed(BrowserNetworkRoute.DIRECT, isShuttingDown = true))
    }

    @Test
    fun sanitizesSuggestedNamesAndProvidesFallbacks() {
        assertEquals("nova-download", CefriumDownloadPolicy.sanitizeFileName(null))
        assertEquals("nova-download", CefriumDownloadPolicy.sanitizeFileName("  "))
        assertEquals("report_2026.pdf", CefriumDownloadPolicy.sanitizeFileName("report 2026.pdf"))
        assertEquals("_.._secret.txt", CefriumDownloadPolicy.sanitizeFileName("""/..\secret.txt"""))
    }

    @Test
    fun limitsFileNameLength() {
        assertEquals(110, CefriumDownloadPolicy.sanitizeFileName("a".repeat(150)).length)
    }
}
