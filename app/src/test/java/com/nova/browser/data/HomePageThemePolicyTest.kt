package com.nova.browser.data

import org.junit.Assert.assertEquals
import org.junit.Test

class HomePageThemePolicyTest {
    @Test fun unknownOrMissingThemeFallsBackToKaliDragon() {
        assertEquals(HomePageTheme.KALI_DRAGON, HomePageTheme.from(null))
        assertEquals(HomePageTheme.KALI_DRAGON, HomePageTheme.from("unknown"))
    }

    @Test fun implementedThemesAreRestoredByName() {
        assertEquals(HomePageTheme.KALI_DRAGON, HomePageTheme.from(HomePageTheme.KALI_DRAGON.name))
        assertEquals(HomePageTheme.LIGHT, HomePageTheme.from(HomePageTheme.LIGHT.name))
    }

    @Test fun legacyMidnightThemeNormalizesToTheImplementedDarkTheme() {
        assertEquals(HomePageTheme.KALI_DRAGON, HomePageTheme.from("MIDNIGHT"))
    }
}
