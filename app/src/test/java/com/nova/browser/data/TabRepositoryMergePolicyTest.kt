package com.nova.browser.data

import com.nova.browser.engine.BrowserTab
import com.nova.browser.engine.EngineType
import com.nova.browser.engine.TabMode
import org.junit.Assert.assertEquals
import org.junit.Test

class TabRepositoryMergePolicyTest {
    private fun tab(id: String) = BrowserTab(
        id = id, url = "https://$id.example", title = id,
        engine = EngineType.CEFRIUM, mode = TabMode.NORMAL
    )

    @Test
    fun staleUiSavePreservesTabsImportedBySync() {
        val merged = TabRepository.mergeTabSnapshots(
            current = listOf(tab("old-tab")),
            persisted = listOf(tab("old-tab"), tab("sync-imported-tab"))
        )
        assertEquals(listOf("old-tab", "sync-imported-tab"), merged.map { it.id })
    }

    @Test
    fun explicitUserCloseRemovesOnlyTheClosedTab() {
        val merged = TabRepository.mergeTabSnapshots(
            current = listOf(tab("remaining-tab")),
            persisted = listOf(tab("remaining-tab"), tab("closed-tab"), tab("sync-imported-tab")),
            removedIds = setOf("closed-tab")
        )
        assertEquals(listOf("remaining-tab", "sync-imported-tab"), merged.map { it.id })
    }
}
