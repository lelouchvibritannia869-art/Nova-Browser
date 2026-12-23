package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CefriumPageResourceAccountingTest {
    @Test fun navigationResetsPerDocumentResourceState() {
        val accounting = CefriumPageResourceAccounting()
        accounting.beginNavigation("https://example.com/first", 1L)
        accounting.currentPageBytes.set(512L)
        accounting.currentPageBlockedRequests.set(3)
        assertTrue(accounting.registerResource("https://example.com/a.js", "https://example.com/first", 1L))
        accounting.beginNavigation("https://next.example/page#section", 2L)
        assertEquals("https://next.example/page", accounting.currentPageUrl)
        assertEquals(0L, accounting.currentPageBytes.get())
        assertEquals(0, accounting.currentPageBlockedRequests.get())
        assertFalse(accounting.completeResource("https://example.com/a.js", 2048L))
        assertEquals(0L, accounting.currentPageBytes.get())
    }

    @Test fun staleRequestCannotBeAttributedToNextDocumentWhenUrlIsReused() {
        val accounting = CefriumPageResourceAccounting()
        val sharedUrl = "https://cdn.example/shared.js"
        accounting.beginNavigation("https://first.example", 1L)
        assertTrue(accounting.registerResource(sharedUrl, "https://first.example", 1L))
        accounting.beginNavigation("https://next.example", 2L)
        assertFalse(accounting.registerResource(sharedUrl, "https://next.example", 2L))
        assertFalse(accounting.completeResource(sharedUrl, 4096L))
        assertEquals(0L, accounting.currentPageBytes.get())
        val nextResource = "https://cdn.example/next.js"
        assertTrue(accounting.registerResource(nextResource, "https://next.example", 2L))
        assertTrue(accounting.completeResource(nextResource, 2048L))
        assertEquals(2048L, accounting.currentPageBytes.get())
    }

    @Test fun documentHistoryOverflowFailsClosedWithoutAttributingBytes() {
        val accounting = CefriumPageResourceAccounting()
        repeat(512) { index ->
            accounting.beginNavigation("https://example.com/document/$index", index + 1L)
        }

        val overflowPage = "https://example.com/document/overflow"
        val resource = "https://cdn.example/overflow.js"
        accounting.beginNavigation(overflowPage, 513L)

        assertFalse(accounting.registerResource(resource, overflowPage, 513L))
        assertFalse(accounting.recordBlockedRequest(overflowPage, 513L))
        assertFalse(accounting.completeResource(resource, 2048L))
        assertEquals(0L, accounting.currentPageBytes.get())
        assertEquals(0, accounting.currentPageBlockedRequests.get())
    }

    @Test fun documentUrlChangeResetsTotalsEvenWhenGenerationIsUnchanged() {
        val accounting = CefriumPageResourceAccounting()
        accounting.beginNavigation("https://first.example", 1L)
        accounting.currentPageBytes.set(1024L)
        accounting.currentPageBlockedRequests.set(2)

        accounting.beginNavigation("https://second.example", 1L)

        assertEquals("https://second.example", accounting.currentPageUrl)
        assertEquals(0L, accounting.currentPageBytes.get())
        assertEquals(0, accounting.currentPageBlockedRequests.get())
    }

    @Test fun ambiguousCurrentDocumentClearsUsageAndPendingOwners() {
        val accounting = CefriumPageResourceAccounting()
        val pageUrl = "https://same.example/page"
        val resourceUrl = "https://cdn.example/pending.js"
        accounting.beginNavigation(pageUrl, 1L)
        assertTrue(accounting.registerResource(resourceUrl, pageUrl, 1L))
        accounting.currentPageBytes.set(1024L)
        accounting.currentPageBlockedRequests.set(2)

        assertTrue(accounting.markPageUrlAmbiguous(pageUrl))

        assertEquals(0L, accounting.currentPageBytes.get())
        assertEquals(0, accounting.currentPageBlockedRequests.get())
        assertFalse(accounting.completeResource(resourceUrl, 4096L))
        assertFalse(accounting.registerResource("https://cdn.example/new.js", pageUrl, 1L))
    }

    @Test fun duplicateResourceRequestForSameUrlFailsClosed() {
        val accounting = CefriumPageResourceAccounting()
        val pageUrl = "https://example.com/page"
        val resourceUrl = "https://cdn.example/shared.js"
        accounting.beginNavigation(pageUrl, 1L)

        assertTrue(accounting.registerResource(resourceUrl, pageUrl, 1L))
        assertFalse(accounting.registerResource(resourceUrl, pageUrl, 1L))
        assertFalse(accounting.completeResource(resourceUrl, 4096L))
        assertEquals(0L, accounting.currentPageBytes.get())
    }

    @Test fun redirectCollisionForSameResourceUrlFailsClosed() {
        val accounting = CefriumPageResourceAccounting()
        val pageUrl = "https://example.com/page"
        val firstUrl = "https://cdn.example/first.js"
        val secondUrl = "https://cdn.example/second.js"
        val finalUrl = "https://cdn.example/final.js"
        accounting.beginNavigation(pageUrl, 1L)
        assertTrue(accounting.registerResource(firstUrl, pageUrl, 1L))
        assertTrue(accounting.registerResource(secondUrl, pageUrl, 1L))

        accounting.redirectResource(firstUrl, finalUrl)
        accounting.redirectResource(secondUrl, finalUrl)

        assertFalse(accounting.completeResource(finalUrl, 8192L))
        assertEquals(0L, accounting.currentPageBytes.get())
    }

    @Test fun pendingOwnerOverflowFailsClosedAcrossPageReuse() {
        val accounting = CefriumPageResourceAccounting()
        val firstPage = "https://first.example/page"
        val nextPage = "https://next.example/page"
        val overflowUrl = "https://cdn.example/overflow.js"
        accounting.beginNavigation(firstPage, 1L)
        repeat(2_048) { index ->
            assertTrue(accounting.registerResource("https://cdn.example/resource/$index.js", firstPage, 1L))
        }

        assertFalse(accounting.registerResource(overflowUrl, firstPage, 1L))
        accounting.beginNavigation(nextPage, 2L)

        assertFalse(accounting.registerResource(overflowUrl, nextPage, 2L))
        assertFalse(accounting.completeResource(overflowUrl, 8192L))
        assertEquals(0L, accounting.currentPageBytes.get())
        assertTrue(accounting.registerResource("https://cdn.example/fresh.js", nextPage, 2L))
    }

    @Test fun subresourceRedirectPreservesItsOriginalPageOwner() {
        val accounting = CefriumPageResourceAccounting()
        val pageUrl = "https://example.com/page"
        val finalUrl = "https://cdn.example/redirected.js"
        accounting.beginNavigation(pageUrl, 1L)
        assertTrue(accounting.registerResource(pageUrl, pageUrl, 1L, isMainFrame = false))

        accounting.redirectResource(pageUrl, finalUrl)

        assertTrue(accounting.completeResource(finalUrl, 1024L))
        assertEquals(1024L, accounting.currentPageBytes.get())
    }

    @Test fun mainFrameRedirectUpdatesTheDocumentOwner() {
        val accounting = CefriumPageResourceAccounting()
        val originalUrl = "https://first.example/page"
        val finalUrl = "https://final.example/page"
        accounting.beginNavigation(originalUrl, 1L)
        assertTrue(accounting.registerResource(originalUrl, originalUrl, 1L, isMainFrame = true))

        accounting.redirectResource(originalUrl, finalUrl)
        accounting.beginNavigation(finalUrl, 1L)

        assertTrue(accounting.completeResource(finalUrl, 2048L))
        assertEquals(2048L, accounting.currentPageBytes.get())
    }

    @Test fun ambiguousRedirectTargetReleasesPendingOwnerCapacity() {
        val accounting = CefriumPageResourceAccounting()
        val firstPage = "https://first.example/page"
        val nextPage = "https://next.example/page"
        val ambiguousSource = "https://cdn.example/source.js"
        val redirectTarget = "https://cdn.example/target.js"
        accounting.beginNavigation(firstPage, 1L)
        assertTrue(accounting.registerResource(ambiguousSource, firstPage, 1L))
        assertFalse(accounting.registerResource(ambiguousSource, firstPage, 1L))
        assertTrue(accounting.registerResource(redirectTarget, firstPage, 1L))

        accounting.redirectResource(ambiguousSource, redirectTarget)
        assertFalse(accounting.completeResource(redirectTarget, 1024L))
        accounting.beginNavigation(nextPage, 2L)

        repeat(2_048) { index ->
            assertTrue(accounting.registerResource("https://cdn.example/fill/$index.js", nextPage, 2L))
        }
    }

    @Test fun ambiguousPageResourceUrlCannotBeReusedByNextPage() {
        val accounting = CefriumPageResourceAccounting()
        val firstPage = "https://first.example/page"
        val nextPage = "https://next.example/page"
        val sharedResource = "https://cdn.example/shared.js"
        accounting.beginNavigation(firstPage, 1L)
        assertTrue(accounting.registerResource(sharedResource, firstPage, 1L))

        assertTrue(accounting.markPageUrlAmbiguous(firstPage))
        accounting.beginNavigation(nextPage, 2L)

        assertFalse(accounting.registerResource(sharedResource, nextPage, 2L))
        assertFalse(accounting.completeResource(sharedResource, 4096L))
        assertEquals(0L, accounting.currentPageBytes.get())
    }

    @Test fun untrackedRedirectCannotConsumeAnActivePageResourceOwner() {
        val accounting = CefriumPageResourceAccounting()
        val pageUrl = "https://example.com/page"
        val targetUrl = "https://cdn.example/target.js"
        accounting.beginNavigation(pageUrl, 1L)
        assertTrue(accounting.registerResource(targetUrl, pageUrl, 1L))

        accounting.redirectResource("https://old.example/untracked.js", targetUrl)

        assertFalse(accounting.completeResource(targetUrl, 4096L))
        assertEquals(0L, accounting.currentPageBytes.get())
    }

    @Test fun redirectedSourceUrlCannotBeReusedByNextPage() {
        val accounting = CefriumPageResourceAccounting()
        val firstPage = "https://first.example/page"
        val nextPage = "https://next.example/page"
        val sourceUrl = "https://cdn.example/source.js"
        accounting.beginNavigation(firstPage, 1L)
        assertTrue(accounting.registerResource(sourceUrl, firstPage, 1L))

        accounting.redirectResource(sourceUrl, "https://cdn.example/final.js")
        accounting.beginNavigation(nextPage, 2L)

        assertFalse(accounting.registerResource(sourceUrl, nextPage, 2L))
        assertFalse(accounting.completeResource(sourceUrl, 4096L))
        assertEquals(0L, accounting.currentPageBytes.get())
    }

    @Test fun ambiguousPageHistoryOverflowDisablesAccounting() {
        val accounting = CefriumPageResourceAccounting()
        repeat(513) { index ->
            accounting.markPageUrlAmbiguous("https://ambiguous.example/$index")
        }
        val pageUrl = "https://example.com/page"

        accounting.beginNavigation(pageUrl, 1L)

        assertFalse(accounting.registerResource("https://cdn.example/resource.js", pageUrl, 1L))
        assertFalse(accounting.recordBlockedRequest(pageUrl, 1L))
        assertFalse(accounting.completeResource("https://cdn.example/resource.js", 1024L))
    }

    @Test fun ambiguousResourceHistoryOverflowDisablesAccounting() {
        val accounting = CefriumPageResourceAccounting()
        val pageUrl = "https://example.com/page"
        accounting.beginNavigation(pageUrl, 1L)
        repeat(4_097) { index ->
            val resourceUrl = "https://cdn.example/resource/$index.js"
            assertTrue(accounting.registerResource(resourceUrl, pageUrl, 1L))
            assertFalse(accounting.registerResource(resourceUrl, pageUrl, 1L))
        }

        assertFalse(accounting.registerResource("https://cdn.example/after.js", pageUrl, 1L))
        assertFalse(accounting.recordBlockedRequest(pageUrl, 1L))
        assertFalse(accounting.completeResource("https://cdn.example/after.js", 1024L))
    }

    @Test fun lateMainFrameRedirectCannotBeReownedByNewDocument() {
        val accounting = CefriumPageResourceAccounting()
        val firstPage = "https://first.example/page"
        val nextPage = "https://next.example/page"
        accounting.beginNavigation(firstPage, 1L)
        assertTrue(accounting.registerResource(firstPage, firstPage, 1L, isMainFrame = true))

        accounting.beginNavigation(nextPage, 1L)
        accounting.redirectResource(firstPage, nextPage)

        assertFalse(accounting.completeResource(nextPage, 8192L))
        assertEquals(0L, accounting.currentPageBytes.get())
    }

    @Test fun clearIsTerminalAndRejectsLateCallbacksAfterReuse() {
        val accounting = CefriumPageResourceAccounting()
        val firstPage = "https://first.example/page"
        val nextPage = "https://next.example/page"
        val sharedResource = "https://cdn.example/shared.js"
        accounting.beginNavigation(firstPage, 1L)
        assertTrue(accounting.registerResource(sharedResource, firstPage, 1L))

        accounting.clear()
        accounting.beginNavigation(nextPage, 2L)

        assertFalse(accounting.registerResource(sharedResource, nextPage, 2L))
        assertFalse(accounting.completeResource(sharedResource, 4096L))
        assertFalse(accounting.recordBlockedRequest(nextPage, 2L))
        assertEquals(0L, accounting.currentPageBytes.get())
    }

    @Test fun blockedRequestsFromPreviousDocumentCannotIncrementCurrentPage() {
        val accounting = CefriumPageResourceAccounting()
        accounting.beginNavigation("https://first.example", 1L)
        accounting.beginNavigation("https://next.example", 2L)
        assertFalse(accounting.recordBlockedRequest("https://first.example", 1L))
        assertEquals(0, accounting.currentPageBlockedRequests.get())
        assertTrue(accounting.recordBlockedRequest("https://next.example", 2L))
        assertEquals(1, accounting.currentPageBlockedRequests.get())
    }
    @Test fun sameUrlReloadFailsClosedForLateSubresourceCallbacks() {
        val accounting = CefriumPageResourceAccounting()
        val pageUrl = "https://same.example/page"
        val resourceUrl = "https://cdn.example/late.js"
        accounting.beginNavigation(pageUrl, 1L)
        assertTrue(accounting.registerResource(resourceUrl, pageUrl, 1L))

        accounting.beginNavigation(pageUrl, 2L)

        assertFalse(accounting.registerResource("https://cdn.example/new.js", pageUrl, 2L))
        assertFalse(accounting.recordBlockedRequest(pageUrl, 2L))
        assertFalse(accounting.completeResource(resourceUrl, 8192L))
        assertEquals(0L, accounting.currentPageBytes.get())
        assertEquals(0, accounting.currentPageBlockedRequests.get())
        assertFalse(accounting.snapshot().isAvailable)
    }

    @Test
    fun firstVisitDataUsageSnapshotIsAvailable() {
        val accounting = CefriumPageResourceAccounting()
        accounting.beginNavigation("https://fresh.example/page", 1L)
        accounting.currentPageBytes.set(1_024L)
        accounting.currentPageBlockedRequests.set(2)

        val snapshot = accounting.snapshot()

        assertTrue(snapshot.isAvailable)
        assertEquals(1_024L, snapshot.bytesReceived)
        assertEquals(2, snapshot.blockedRequests)
    }

}
