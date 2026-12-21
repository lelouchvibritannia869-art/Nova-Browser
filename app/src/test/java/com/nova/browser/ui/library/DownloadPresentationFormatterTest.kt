package com.nova.browser.ui.library

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadPresentationFormatterTest {
    @Test
    fun usesMegabytesForEverySizeBelowOneGigabyteWithoutHidingSmallFiles() {
        assertEquals("0 MB", DownloadPresentationFormatter.formatBytes(0L, Locale.US))
        assertEquals("0.000000954 MB", DownloadPresentationFormatter.formatBytes(1L, Locale.US))
        assertEquals("0.000976563 MB", DownloadPresentationFormatter.formatBytes(1024L, Locale.US))
        assertEquals("1 MB", DownloadPresentationFormatter.formatBytes(1024L * 1024L, Locale.US))
        assertEquals("1023.999999046 MB", DownloadPresentationFormatter.formatBytes((1L shl 30) - 1L, Locale.US))
    }

    @Test
    fun switchesToGigabytesAtOneGigabyte() {
        assertEquals("1 GB", DownloadPresentationFormatter.formatBytes(1L shl 30, Locale.US))
        assertEquals("1.5 GB", DownloadPresentationFormatter.formatBytes(3L shl 29, Locale.US))
    }

    @Test
    fun usesTheSuppliedLocaleForDecimalSeparators() {
        assertEquals("1,5 MB", DownloadPresentationFormatter.formatBytes(3L shl 19, Locale.GERMANY))
    }

    @Test
    fun negativeByteCountsAreSafelyClamped() {
        assertEquals("0 MB", DownloadPresentationFormatter.formatBytes(-1L, Locale.US))
    }
}
