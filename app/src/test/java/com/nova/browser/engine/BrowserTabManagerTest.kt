package com.nova.browser.engine

import org.junit.Assert.*
import org.junit.Test

class BrowserTabManagerTest {
    @Test fun createsAndSelectsTabs() {
        val manager = BrowserTabManager()
        val first = manager.create(url = "https://one.example")
        val second = manager.create(url = "https://two.example")
        assertEquals(2, manager.count())
        assertEquals(second.id, manager.activeTabId)
        assertTrue(manager.select(first.id))
        assertEquals(first.id, manager.activeTabId)
    }

    @Test fun closeSelectsNeighborAndNeverPersistsPrivateTabs() {
        val manager = BrowserTabManager()
        val normal = manager.create(url = "https://normal.example")
        val private = manager.create(TabMode.PRIVATE, "https://private.example")
        val guest = manager.create(TabMode.GUEST, "https://guest.example")
        assertEquals(3, manager.count())
        assertEquals(listOf(normal), manager.normalTabs())
        manager.close(guest.id)
        assertEquals(private.id, manager.activeTabId)
        manager.close(private.id)
        assertEquals(normal.id, manager.activeTabId)
        assertEquals(listOf(normal), manager.normalTabs())
    }

    @Test fun groupWorkspaceAndRenameAreStoredPerTab() {
        val manager = BrowserTabManager()
        val tab = manager.create()
        assertTrue(manager.rename(tab.id, "Research"))
        assertTrue(manager.setGroup(tab.id, "School"))
        assertTrue(manager.setWorkspace(tab.id, "Study"))
        val updated = manager.find(tab.id)!!
        assertEquals("Research", updated.title)
        assertEquals("School", updated.groupName)
        assertEquals("Study", updated.workspace)
        assertFalse(manager.rename(tab.id, "  "))
        assertFalse(manager.setWorkspace(tab.id, "  "))
    }

    @Test fun normalTabLimitIsExplicitAndPrivateModesRemainAvailable() {
        val manager = BrowserTabManager()
        repeat(BrowserTabManager.MAX_NORMAL_TABS) { manager.create() }
        assertFalse(manager.canCreate(TabMode.NORMAL))
        assertTrue(manager.canCreate(TabMode.PRIVATE))
        assertTrue(manager.canCreate(TabMode.GUEST))
        assertTrue(runCatching { manager.create(TabMode.NORMAL) }.isFailure)
    }

    @Test fun restoredActiveIdFallsBackWhenMissing() {
        val tab = BrowserTab(url = "https://restore.example")
        val manager = BrowserTabManager(listOf(tab), "missing")
        assertEquals(tab.id, manager.activeTabId)
    }
    @Test fun privateAndGuestTabsHaveABoundedCombinedLimit() {
        val manager = BrowserTabManager()
        manager.create(TabMode.PRIVATE)
        manager.create(TabMode.GUEST)
        assertFalse(manager.canCreate(TabMode.PRIVATE))
        assertFalse(manager.canCreate(TabMode.GUEST))
        assertEquals(BrowserTabManager.MAX_EPHEMERAL_TABS, manager.all().count { it.mode != TabMode.NORMAL })
    }

}
