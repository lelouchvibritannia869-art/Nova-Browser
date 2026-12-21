package com.nova.browser.ui.theme

import android.graphics.Color
import com.nova.browser.data.HomePageTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserUiPaletteTest {
    @Test
    fun darkThemePreservesNovaDarkSurfaceColors() {
        val palette = BrowserUiPalette.from(HomePageTheme.KALI_DRAGON)
        assertFalse(palette.isLight)
        assertEquals(Color.rgb(23, 21, 29), palette.page)
        assertEquals(Color.rgb(36, 33, 44), palette.surface)
        assertEquals(Color.rgb(56, 51, 66), palette.border)
    }

    @Test
    fun lightThemeUsesLightSurfaceColors() {
        val palette = BrowserUiPalette.from(HomePageTheme.LIGHT)
        assertTrue(palette.isLight)
        assertEquals(Color.rgb(245, 244, 248), palette.page)
        assertEquals(Color.WHITE, palette.surface)
        assertEquals(Color.rgb(234, 230, 239), palette.border)
    }
}
