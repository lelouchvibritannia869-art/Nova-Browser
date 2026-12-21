package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BrowserEngineBudgetControllerTest {
    @Test fun evictionSkipsPinnedAndEphemeralTabs() {
        val tabs = BrowserTabManager()
        val normal = tabs.create(TabMode.NORMAL)
        val privateTab = tabs.create(TabMode.PRIVATE)
        val guestTab = tabs.create(TabMode.GUEST)
        val candidate = BrowserEngineBudgetController.evictionCandidate(
            listOf(normal.id, privateTab.id, guestTab.id), tabs, setOf(privateTab.id)
        )
        assertEquals(normal.id, candidate)
    }

    @Test fun noEligibleBackgroundEngineReturnsNull() {
        val tabs = BrowserTabManager()
        val active = tabs.create(TabMode.NORMAL)
        assertNull(BrowserEngineBudgetController.evictionCandidate(listOf(active.id), tabs, setOf(active.id)))
    }
}
