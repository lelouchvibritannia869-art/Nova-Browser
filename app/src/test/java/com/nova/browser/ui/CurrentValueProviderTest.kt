package com.nova.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class CurrentValueProviderTest {
    private data class FakeManager(
        val tabIds: List<String>,
        val activeUrl: String,
        val activeTitle: String
    )

    @Test
    fun openDialogsReadTheReplacementManagerAfterSync() {
        var currentManager = FakeManager(listOf("tab-before-sync"), "https://old.example", "Old tab")
        val provider = CurrentValueProvider { currentManager }

        // These callbacks model an open tab-switcher refresh and Reading List save.
        val refreshTabIds = { provider.current().tabIds }
        val saveCurrentPage = {
            val manager = provider.current()
            manager.activeUrl to manager.activeTitle
        }

        assertEquals(listOf("tab-before-sync"), refreshTabIds())
        assertEquals("https://old.example" to "Old tab", saveCurrentPage())

        currentManager = FakeManager(listOf("tab-after-sync"), "https://new.example", "New tab")
        assertEquals(listOf("tab-after-sync"), refreshTabIds())
        assertEquals("https://new.example" to "New tab", saveCurrentPage())
    }
}
