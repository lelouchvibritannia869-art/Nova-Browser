package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class CefriumPageResourceAccountingTest {
    @Test fun navigationResetsPerDocumentResourceState() {
        val accounting = CefriumPageResourceAccounting()
        accounting.currentPageBytes.set(512L)
        accounting.currentPageBlockedRequests.set(3)
        accounting.resourceOwners["https://example.com/a.js"] = "https://example.com/"
        accounting.beginNavigation("https://next.example/page#section")
        assertEquals("https://next.example/page", accounting.currentPageUrl)
        assertEquals(0L, accounting.currentPageBytes.get())
        assertEquals(0, accounting.currentPageBlockedRequests.get())
        assertEquals(0, accounting.resourceOwners.size)
    }
}
