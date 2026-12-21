package com.nova.browser.ui.library

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadPresentationFormatterTest {
    @Test
    fun usesMegabytesForEverySizeBelowOneGigabyteWithoutHidingSmallFiles() {
        assertEquals("0 MB", DownloadPresentationFormatter.formatBytes(0L))
        assertEquals("0.000000954 MB", DownloadPresentationFormatter.formatBytes(1L))
        assertEquals("0.000976563 MB", DownloadPresentationFormatter.formatBytes(1024L))
        assertEquals("1 MB", DownloadPresentationFormatter.formatBytes(1024L * 1024L))
        assertEquals("1023.999999046 MB", DownloadPresentationFormatter.formatBytes((1L shl 30) - 1L))
    }

    @Test
    fun switchesToGigabytesAtOneGigabyte() {
        assertEquals("1 GB", DownloadPresentationFormatter.formatBytes(1L shl 30))
        assertEquals("1.5 GB", DownloadPresentationFormatter.formatBytes(3L shl 29))
    }

    @Test
    fun negativeByteCountsAreSafelyClamped() {
        assertEquals("0 MB", DownloadPresentationFormatter.formatBytes(-1L))
    }
}
