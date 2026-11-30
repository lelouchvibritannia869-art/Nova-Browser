package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserTabManagerTest {
    @Test fun privateAndGuestTabsDoNotConsumeNormalTabLimit() {
        val manager = BrowserTabManager()
        repeat(BrowserTabManager.MAX_NORMAL_TABS) { manager.create(TabMode.NORMAL) }
        assertFalse(manager.canCreate(TabMode.NORMAL))
        assertTrue(manager.canCreate(TabMode.PRIVATE))
        assertTrue(manager.canCreate(TabMode.GUEST))
        manager.create(TabMode.PRIVATE)
        manager.create(TabMode.GUEST)
        assertEquals(BrowserTabManager.MAX_NORMAL_TABS + 2, manager.count())
    }

    @Test fun repeatedTabSwitchingKeepsAValidActiveTabAndEnginePolicy() {
        val manager = BrowserTabManager()
        val ids = (0 until 20).map { manager.create(TabMode.NORMAL).id }
        repeat(500) { index -> assertTrue(manager.select(ids[index % ids.size])) }
        assertTrue(manager.activeTabId?.let { it in ids } == true)
        assertEquals(EngineType.CEFRIUM, EngineSelectionPolicy.preferredEngine(TabMode.NORMAL))
        assertEquals(EngineType.GECKO, EngineSelectionPolicy.preferredEngine(TabMode.PRIVATE))
        assertEquals(EngineType.GECKO, EngineSelectionPolicy.preferredEngine(TabMode.GUEST))
    }
}
