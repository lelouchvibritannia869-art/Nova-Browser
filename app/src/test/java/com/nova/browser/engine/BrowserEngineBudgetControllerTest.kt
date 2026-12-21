package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BrowserEngineBudgetControllerTest {
    @Test fun evictionSkipsActivePinnedAndEphemeralTabs() {
        val tabs = BrowserTabManager()
        val activeNormal = tabs.create(TabMode.NORMAL)
        val backgroundNormal = tabs.create(TabMode.NORMAL)
        val privateTab = tabs.create(TabMode.PRIVATE)
        val guestTab = tabs.create(TabMode.GUEST)
        val candidate = BrowserEngineBudgetController.evictionCandidate(
            listOf(activeNormal.id, backgroundNormal.id, privateTab.id, guestTab.id),
            tabs,
            setOf(activeNormal.id, privateTab.id)
        )
        assertEquals(backgroundNormal.id, candidate)
    }

    @Test fun noEligibleBackgroundEngineReturnsNull() {
        val tabs = BrowserTabManager()
        val active = tabs.create(TabMode.NORMAL)
        assertNull(BrowserEngineBudgetController.evictionCandidate(listOf(active.id), tabs, setOf(active.id)))
    }
}
