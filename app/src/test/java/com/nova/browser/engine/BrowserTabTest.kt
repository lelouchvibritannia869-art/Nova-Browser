package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserTabTest {
    @Test fun normalTabsAreNotPrivate() {
        assertFalse(BrowserTab(mode = TabMode.NORMAL).isPrivate)
    }

    @Test fun privateAndGuestTabsArePrivate() {
        assertTrue(BrowserTab(mode = TabMode.PRIVATE).isPrivate)
        assertTrue(BrowserTab(mode = TabMode.GUEST).isPrivate)
    }

    @Test fun newNormalTabsDefaultToCefrium() {
        assertEquals(EngineType.CEFRIUM, BrowserTab().engine)
    }
}
