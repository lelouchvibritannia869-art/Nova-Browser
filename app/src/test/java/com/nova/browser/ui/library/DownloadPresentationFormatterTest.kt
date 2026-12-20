package com.nova.browser.ui.library

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class DownloadPresentationFormatterTest {
    @Test
    fun formatsSmallValuesAsBytes() {
        assertEquals("0 B", DownloadPresentationFormatter.formatBytes(0))
        assertEquals("512 B", DownloadPresentationFormatter.formatBytes(512))
    }

    @Test
    fun formatsKilobytes() = withUsLocale {
        assertEquals("1.0 KB", DownloadPresentationFormatter.formatBytes(1024))
    }

    @Test
    fun formatsMegabytes() = withUsLocale {
        assertEquals("1.0 MB", DownloadPresentationFormatter.formatBytes(1024L * 1024L))
    }

    private fun withUsLocale(assertions: () -> Unit) {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            assertions()
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
