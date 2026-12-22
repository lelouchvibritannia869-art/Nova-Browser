package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserTabRestorePolicyTest {
    @Test fun startupRestoresOnlyNormalTabsAndValidActiveId() {
        val normal = BrowserTab(id = "normal")
        val ephemeral = BrowserTab(id = "private", mode = TabMode.PRIVATE)

        val snapshot = BrowserTabRestorePolicy.initial(listOf(normal, ephemeral), "private")

        assertEquals(listOf(normal), snapshot.tabs)
        assertEquals("normal", snapshot.activeTabId)
    }

    @Test fun syncRefreshKeepsExistingPrivateAndGuestTabsOutOfPersistedSnapshot() {
        val restored = BrowserTab(id = "synced")
        val privateTab = BrowserTab(id = "private", mode = TabMode.PRIVATE)
        val guestTab = BrowserTab(id = "guest", mode = TabMode.GUEST)

        val snapshot = BrowserTabRestorePolicy.afterSync(
            restoredTabs = listOf(restored),
            existingTabs = listOf(privateTab, guestTab),
            existingActiveId = "guest",
            persistedActiveId = "synced"
        )

        assertEquals(listOf("synced", "private", "guest"), snapshot.tabs.map { it.id })
        assertEquals("guest", snapshot.activeTabId)
        assertTrue(snapshot.tabs.filter { it.mode != TabMode.NORMAL }.all { it.id in setOf("private", "guest") })
    }

    @Test fun syncRefreshUsesPersistedNormalActiveIdWhenNoEphemeralTabWasActive() {
        val first = BrowserTab(id = "first")
        val selected = BrowserTab(id = "selected")
        val snapshot = BrowserTabRestorePolicy.afterSync(
            restoredTabs = listOf(first, selected), existingTabs = emptyList(),
            existingActiveId = null, persistedActiveId = "selected"
        )
        assertEquals("selected", snapshot.activeTabId)
    }

    @Test fun syncRefreshFallsBackToFirstAvailableTabWhenSavedIdIsMissing() {
        val first = BrowserTab(id = "first")
        val snapshot = BrowserTabRestorePolicy.afterSync(
            restoredTabs = listOf(first), existingTabs = emptyList(),
            existingActiveId = "missing", persistedActiveId = "also-missing"
        )
        assertEquals("first", snapshot.activeTabId)
        assertFalse(snapshot.tabs.isEmpty())
    }
}
