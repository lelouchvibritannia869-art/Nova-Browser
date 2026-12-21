package com.nova.browser.ui.library

import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/** Pure download-size formatting shared by browser surfaces. */
internal object DownloadPresentationFormatter {
    private const val BYTES_PER_MEGABYTE = 1024.0 * 1024.0
    private const val BYTES_PER_GIGABYTE = 1024.0 * 1024.0 * 1024.0

    fun formatBytes(value: Long, locale: Locale = Locale.getDefault()): String {
        val bytes = value.coerceAtLeast(0L)
        return if (bytes < (1L shl 30)) {
            "${formatAmount(bytes / BYTES_PER_MEGABYTE, locale)} MB"
        } else {
            "${formatAmount(bytes / BYTES_PER_GIGABYTE, locale)} GB"
        }
    }

    // Nine decimal places keep even a one-byte file visibly non-zero in MB.
    private fun formatAmount(value: Double, locale: Locale): String =
        DecimalFormat("0.#########", DecimalFormatSymbols.getInstance(locale)).apply {
            roundingMode = RoundingMode.HALF_UP
        }.format(value)
}
