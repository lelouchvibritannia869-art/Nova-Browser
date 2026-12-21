package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserTabCollectionTest {
    @Test fun initialStorageKeepsOnlyTheFirstTabForEachId() {
        val first = BrowserTab(url = "https://first.example")
        val duplicate = first.copy(url = "https://duplicate.example")
        val collection = BrowserTabCollection(listOf(first, duplicate))
        assertEquals(1, collection.size)
        assertEquals(first.url, collection.single().url)
    }

    @Test fun indexedMutationsPreserveOrderAndReturnPreviousItems() {
        val first = BrowserTab(url = "https://first.example")
        val second = BrowserTab(url = "https://second.example")
        val inserted = BrowserTab(url = "https://inserted.example")
        val replacement = BrowserTab(url = "https://replacement.example")
        val collection = BrowserTabCollection(listOf(first, second))
        collection.add(1, inserted)
        assertEquals(listOf(first.id, inserted.id, second.id), collection.map { it.id })
        assertEquals(inserted.id, collection.set(1, replacement).id)
        assertEquals(first.id, collection.removeAt(0).id)
        assertEquals(listOf(replacement.id, second.id), collection.map { it.id })
    }

    @Test fun addAndSetRejectDuplicateIdsButAllowReplacingTheSameIndex() {
        val first = BrowserTab(url = "https://first.example")
        val second = BrowserTab(url = "https://second.example")
        val collection = BrowserTabCollection(listOf(first, second))
        val duplicate = first.copy(url = "https://duplicate.example")
        assertIllegalArgument { collection.add(duplicate) }
        assertIllegalArgument { collection[1] = duplicate }
        val sameIdReplacement = first.copy(url = "https://updated.example")
        assertEquals(first.id, collection.set(0, sameIdReplacement).id)
        assertEquals(first.id, collection[0].id)
    }

    private fun assertIllegalArgument(action: () -> Unit) {
        var rejected = false
        try { action() } catch (_: IllegalArgumentException) { rejected = true }
        assertTrue("Duplicate tab ID should be rejected", rejected)
    }
}
