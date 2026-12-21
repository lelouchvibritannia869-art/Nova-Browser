package com.nova.browser.ui.theme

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
        assertEquals(0xFF17151D.toInt(), palette.page)
        assertEquals(0xFF24212C.toInt(), palette.surface)
        assertEquals(0xFF383342.toInt(), palette.border)
    }

    @Test
    fun lightThemeUsesLightSurfaceColors() {
        val palette = BrowserUiPalette.from(HomePageTheme.LIGHT)
        assertTrue(palette.isLight)
        assertEquals(0xFFF5F4F8.toInt(), palette.page)
        assertEquals(0xFFFFFFFF.toInt(), palette.surface)
        assertEquals(0xFFEAE6EF.toInt(), palette.border)
    }
}
