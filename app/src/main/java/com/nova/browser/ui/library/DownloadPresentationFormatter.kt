package com.nova.browser.ui.library

/** Pure download-size formatting shared by browser surfaces. */
internal object DownloadPresentationFormatter {
    fun formatBytes(value: Long): String = when {
        value < 1024 -> "$value B"
        value < 1024 * 1024 -> "%.1f KB".format(value / 1024.0)
        else -> "%.1f MB".format(value / (1024.0 * 1024.0))
    }
}
