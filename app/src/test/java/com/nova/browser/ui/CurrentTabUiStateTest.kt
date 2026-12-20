package com.nova.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CurrentTabUiStateTest {
    private data class FakeTab(val mode: String, val url: String, val title: String)
    private data class FakeManager(val tabs: List<FakeTab>, val activeId: String?, val active: FakeTab?)

    @Test
    fun openTabSwitcherRefreshReadsReplacementManager() {
        var manager = FakeManager(
            tabs = listOf(FakeTab("normal", "https://old.example", "Old")),
            activeId = "old-tab",
            active = null
        )
        val provider = CurrentValueProvider { manager }
        val state = CurrentTabSwitcherState(provider, { it.tabs }, { it.activeId })

        assertEquals(listOf(FakeTab("normal", "https://old.example", "Old")), state.tabs())
        assertEquals("old-tab", state.activeTabId())

        manager = FakeManager(
            tabs = listOf(FakeTab("normal", "https://new.example", "New")),
            activeId = "new-tab",
            active = null
        )
        assertEquals(listOf(FakeTab("normal", "https://new.example", "New")), state.tabs())
        assertEquals("new-tab", state.activeTabId())
    }

    @Test
    fun openReadingListDialogSavesUrlAndTitleFromReplacementActiveTab() {
        var manager = FakeManager(
            tabs = emptyList(),
            activeId = "old-tab",
            active = FakeTab("normal", "https://old.example", "Old title")
        )
        val provider = CurrentValueProvider { manager }
        val pageProvider = CurrentLibraryPageProvider(
            managerProvider = provider,
            activeTab = { it.active },
            isNormalTab = { it.mode == "normal" },
            url = { it.url },
            title = { it.title },
            fallbackUrl = { "https://fallback.example" }
        )

        assertEquals(CurrentLibraryPage("https://old.example", "Old title"), pageProvider.currentPage())
        manager = FakeManager(
            tabs = emptyList(),
            activeId = "new-tab",
            active = FakeTab("normal", "https://new.example", "New title")
        )
        assertEquals(CurrentLibraryPage("https://new.example", "New title"), pageProvider.currentPage())

        manager = FakeManager(tabs = emptyList(), activeId = "private-tab", active = FakeTab("private", "https://private.example", "Private"))
        assertNull(pageProvider.currentPage())
    }
}
