package com.nova.browser.data

import org.junit.Assert.assertEquals
import org.junit.Test

class HomePageThemePolicyTest {
    @Test fun unknownOrMissingThemeFallsBackToKaliDragon() {
        assertEquals(HomePageTheme.KALI_DRAGON, HomePageTheme.from(null))
        assertEquals(HomePageTheme.KALI_DRAGON, HomePageTheme.from("unknown"))
    }

    @Test fun knownThemesAreRestoredByName() {
        HomePageTheme.values().forEach { theme -> assertEquals(theme, HomePageTheme.from(theme.name)) }
    }
}
