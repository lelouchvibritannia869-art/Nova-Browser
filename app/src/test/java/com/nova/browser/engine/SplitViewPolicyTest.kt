package com.nova.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitViewPolicyTest {
    private val normalA = BrowserTab(id = "a", url = "https://example.com", mode = TabMode.NORMAL)
    private val normalB = BrowserTab(id = "b", url = "https://mozilla.org", mode = TabMode.NORMAL)
    private val privateTab = BrowserTab(id = "p", url = "https://example.org", mode = TabMode.PRIVATE)

    @Test fun deniesSplitViewOnLowMemoryDevices() {
        val decision = SplitViewPolicy.canEnter(1, normalA, normalB)
        assertFalse(decision.allowed)
        assertNotNull(decision.reason)
    }

    @Test fun deniesSplitViewForIsolatedOrSameTabs() {
        assertFalse(SplitViewPolicy.canEnter(2, privateTab, normalB).allowed)
        assertFalse(SplitViewPolicy.canEnter(2, normalA, privateTab).allowed)
        assertFalse(SplitViewPolicy.canEnter(2, normalA, normalA).allowed)
        assertFalse(SplitViewPolicy.canEnter(2, normalA, null).allowed)
    }

    @Test fun allowsSplitViewForTwoDistinctNormalTabsWhenBudgetPermits() {
        val decision = SplitViewPolicy.canEnter(2, normalA, normalB)
        assertTrue(decision.allowed)
        assertFalse(SplitViewPolicy.shouldExitOnBudgetChange(2, normalA, normalB))
        assertTrue(SplitViewPolicy.shouldExitOnBudgetChange(1, normalA, normalB))
    }
}
