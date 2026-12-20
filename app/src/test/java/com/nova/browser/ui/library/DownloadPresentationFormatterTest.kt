package com.nova.browser.ui.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadPresentationFormatterTest {
    @Test
    fun formatsSmallValuesAsBytes() {
        assertEquals("0 B", DownloadPresentationFormatter.formatBytes(0))
        assertEquals("512 B", DownloadPresentationFormatter.formatBytes(512))
    }

    @Test
    fun formatsKilobytes() {
        assertTrue(DownloadPresentationFormatter.formatBytes(1024).matches(Regex("1[.,]0 KB")))
    }

    @Test
    fun formatsMegabytes() {
        assertTrue(DownloadPresentationFormatter.formatBytes(1024L * 1024L).matches(Regex("1[.,]0 MB")))
    }
}
