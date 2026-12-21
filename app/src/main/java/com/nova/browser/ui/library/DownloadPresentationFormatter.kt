package com.nova.browser.ui.library

import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/** Pure download-size formatting shared by browser surfaces. */
internal object DownloadPresentationFormatter {
    private const val BYTES_PER_MEGABYTE = 1024.0 * 1024.0
    private const val BYTES_PER_GIGABYTE = 1024.0 * 1024.0 * 1024.0

    fun formatBytes(value: Long): String {
        val bytes = value.coerceAtLeast(0L)
        return if (bytes < (1L shl 30)) {
            "${formatAmount(bytes / BYTES_PER_MEGABYTE)} MB"
        } else {
            "${formatAmount(bytes / BYTES_PER_GIGABYTE)} GB"
        }
    }

    // Nine decimal places keep even a one-byte file visibly non-zero in MB.
    private fun formatAmount(value: Double): String =
        DecimalFormat("0.#########", DecimalFormatSymbols.getInstance(Locale.US)).apply {
            roundingMode = RoundingMode.HALF_UP
        }.format(value)
}
