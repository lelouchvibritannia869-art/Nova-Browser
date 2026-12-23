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
    fun newerPersistedTabWinsOverStaleActivitySnapshot() {
        val stale = tab("shared-tab").copy(url = "https://stale.example", lastAccessedAt = 100)
        val synced = tab("shared-tab").copy(url = "https://synced.example", lastAccessedAt = 200)
        val merged = TabRepository.mergeTabSnapshots(listOf(stale), listOf(synced))
        assertEquals("https://synced.example", merged.single().url)
    }

    @Test
    fun newerLocalTabEditWinsOverPersistedSnapshot() {
        val local = tab("shared-tab").copy(url = "https://local-new.example", lastAccessedAt = 300)
        val persisted = tab("shared-tab").copy(url = "https://persisted-old.example", lastAccessedAt = 200)
        val merged = TabRepository.mergeTabSnapshots(listOf(local), listOf(persisted))
        assertEquals("https://local-new.example", merged.single().url)
    }

    @Test
    fun explicitUserCloseRemovesOnlyTheClosedTab() {
        val merged = TabRepository.mergeTabSnapshots(
            current = listOf(tab("remaining-tab").copy(lastAccessedAt = 300L)),
            persisted = listOf(
                tab("remaining-tab").copy(lastAccessedAt = 100L),
                tab("closed-tab").copy(lastAccessedAt = 50L),
                tab("sync-imported-tab").copy(lastAccessedAt = 200L)
            ),
            removedIds = setOf("closed-tab")
        )
        assertEquals(listOf("remaining-tab", "sync-imported-tab"), merged.map { it.id })
    }

    @Test
    fun staleUiMergeNeverExceedsNormalTabLimit() {
        val current = (0 until 50).map { index -> tab("current-$index").copy(lastAccessedAt = index.toLong()) }
        val persisted = current + tab("sync-imported").copy(lastAccessedAt = 10_000L)
        val merged = TabRepository.mergeTabSnapshots(current, persisted)
        assertEquals(50, merged.size)
        org.junit.Assert.assertTrue(merged.any { it.id == "sync-imported" })
    }
}
