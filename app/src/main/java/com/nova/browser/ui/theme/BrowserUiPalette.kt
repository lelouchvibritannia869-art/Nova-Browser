package com.nova.browser.ui.theme

import android.graphics.Color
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
            page = Color.rgb(23, 21, 29),
            surface = Color.rgb(36, 33, 44),
            foreground = Color.rgb(231, 225, 239),
            muted = Color.rgb(184, 177, 194),
            accent = Color.rgb(155, 134, 200),
            border = Color.rgb(56, 51, 66)
        )

        private fun light(): BrowserUiPalette = BrowserUiPalette(
            isLight = true,
            page = Color.rgb(245, 244, 248),
            surface = Color.WHITE,
            foreground = Color.rgb(64, 56, 74),
            muted = Color.rgb(130, 123, 137),
            accent = Color.rgb(155, 134, 200),
            border = Color.rgb(234, 230, 239)
        )
    }
}
