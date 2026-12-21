package com.nova.browser.ui.theme

import com.nova.browser.data.HomePageTheme

/** Shared color tokens for browser-owned native surfaces. */
internal data class BrowserUiPalette(
    val isLight: Boolean,
    val page: Int,
    val surface: Int,
    val foreground: Int,
    val muted: Int,
    val accent: Int,
    val border: Int
) {
    companion object {
        fun from(theme: HomePageTheme): BrowserUiPalette =
            if (theme == HomePageTheme.LIGHT) light() else dark()

        fun dark(): BrowserUiPalette = BrowserUiPalette(
            isLight = false,
            page = 0xFF17151D.toInt(),
            surface = 0xFF24212C.toInt(),
            foreground = 0xFFE7E1EF.toInt(),
            muted = 0xFFB8B1C2.toInt(),
            accent = 0xFF9B86C8.toInt(),
            border = 0xFF383342.toInt()
        )

        private fun light(): BrowserUiPalette = BrowserUiPalette(
            isLight = true,
            page = 0xFFF5F4F8.toInt(),
            surface = 0xFFFFFFFF.toInt(),
            foreground = 0xFF40384A.toInt(),
            muted = 0xFF827B89.toInt(),
            accent = 0xFF9B86C8.toInt(),
            border = 0xFFEAE6EF.toInt()
        )
    }
}
