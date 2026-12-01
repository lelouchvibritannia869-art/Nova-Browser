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
        repeat(500) { index ->
            val expectedId = ids[index % ids.size]
            assertTrue(manager.select(expectedId))
            assertEquals(expectedId, manager.activeTabId)
        }
        assertTrue(manager.activeTabId?.let { it in ids } == true)
        assertEquals(EngineType.CEFRIUM, EngineSelectionPolicy.preferredEngine(TabMode.NORMAL))
        assertEquals(EngineType.GECKO, EngineSelectionPolicy.preferredEngine(TabMode.PRIVATE))
        assertEquals(EngineType.GECKO, EngineSelectionPolicy.preferredEngine(TabMode.GUEST))
    }
    @Test fun closingActiveTabSelectsNeighborAndNormalTabsFiltersEphemeral() {
        val manager = BrowserTabManager()
        val first = manager.create(TabMode.NORMAL)
        val second = manager.create(TabMode.NORMAL)
        val third = manager.create(TabMode.NORMAL)
        manager.create(TabMode.PRIVATE)
        assertEquals(3, manager.normalTabs().size)
        manager.select(second.id)
        manager.close(second.id)
        assertEquals(third.id, manager.activeTabId)
    }

    @Test fun tabMetadataUpdatesRejectBlankNames() {
        val manager = BrowserTabManager()
        val tab = manager.create()
        assertFalse(manager.rename(tab.id, "   "))
        assertTrue(manager.rename(tab.id, "  Research  "))
        assertEquals("Research", manager.find(tab.id)?.title)
        assertTrue(manager.setGroup(tab.id, "  Work  "))
        assertEquals("Work", manager.find(tab.id)?.groupName)
        assertTrue(manager.setGroup(tab.id, "   "))
        assertEquals(null, manager.find(tab.id)?.groupName)
        assertFalse(manager.setWorkspace(tab.id, "  "))
        assertTrue(manager.setWorkspace(tab.id, "  Personal  "))
        assertEquals("Personal", manager.find(tab.id)?.workspace)
    }

    @Test fun missingRestoredActiveIdFallsBackToFirstTab() {
        val first = BrowserTab(url = "https://example.com")
        val second = BrowserTab(url = "https://example.org")
        val manager = BrowserTabManager(listOf(first, second), "missing-id")
        assertEquals(first.id, manager.activeTabId)
    }

    @Test fun normalAndEphemeralTabCapsAreIndependentAndBounded() {
        val manager = BrowserTabManager()
        repeat(BrowserTabManager.MAX_NORMAL_TABS) { manager.create(TabMode.NORMAL) }
        manager.create(TabMode.PRIVATE)
        manager.create(TabMode.GUEST)
        assertFalse(manager.canCreate(TabMode.NORMAL))
        assertFalse(manager.canCreate(TabMode.PRIVATE))
        assertFalse(manager.canCreate(TabMode.GUEST))
        assertEquals(BrowserTabManager.MAX_NORMAL_TABS + BrowserTabManager.MAX_EPHEMERAL_TABS, manager.count())
    }

}
