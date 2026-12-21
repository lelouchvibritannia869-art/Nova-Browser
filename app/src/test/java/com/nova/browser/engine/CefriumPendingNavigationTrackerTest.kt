package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CefriumPendingNavigationTrackerTest {
    @Test fun olderLoadStartCannotConsumeNewerNavigationGeneration() {
        val tracker = CefriumPendingNavigationTracker()
        tracker.reserve("https://first.example", 1L)
        tracker.reserve("https://second.example", 2L)

        assertEquals(PendingNavigationStart.Stale, tracker.consumeLoadStart("https://first.example", 2L))
        assertEquals(PendingNavigationStart.Matched(2L), tracker.consumeLoadStart("https://second.example", 2L))
    }

    @Test fun stalePendingRequestKeepsItsOriginalGeneration() {
        val tracker = CefriumPendingNavigationTracker()
        tracker.reserve("https://first.example", 1L)
        tracker.reserve("https://second.example", 2L)

        assertEquals(
            PendingNavigationRequestResolution.Matched(1L),
            tracker.resolveRequest("https://first.example", hasSeenDocumentUrl = false)
        )
        assertEquals(
            PendingNavigationRequestResolution.Matched(2L),
            tracker.resolveRequest("https://second.example", hasSeenDocumentUrl = false)
        )
    }

    @Test fun previouslySeenRequestWithoutPendingNavigationFailsClosed() {
        val tracker = CefriumPendingNavigationTracker()
        assertEquals(
            PendingNavigationRequestResolution.PreviouslySeen,
            tracker.resolveRequest("https://seen.example", hasSeenDocumentUrl = true)
        )
    }

    @Test fun newRequestWithoutPendingNavigationCanBeReserved() {
        val tracker = CefriumPendingNavigationTracker()
        assertEquals(
            PendingNavigationRequestResolution.New,
            tracker.resolveRequest("https://new.example", hasSeenDocumentUrl = false)
        )
    }

    @Test fun redirectMovesPendingGenerationToFinalUrl() {
        val tracker = CefriumPendingNavigationTracker()
        tracker.reserve("http://first.example", 4L)
        tracker.redirect("http://first.example", "https://final.example#top")

        assertEquals(PendingNavigationStart.Matched(4L), tracker.consumeLoadStart("https://final.example", 4L))
    }

    @Test fun repeatedSameUrlReservationKeepsOnlyTheLatestGeneration() {
        val tracker = CefriumPendingNavigationTracker()
        tracker.reserve("https://same.example", 5L)
        tracker.reserve("https://same.example#reload", 6L)

        assertEquals(PendingNavigationStart.Matched(6L), tracker.consumeLoadStart("https://same.example", 6L))
        assertNull(tracker.generationFor("https://same.example"))
    }
}
