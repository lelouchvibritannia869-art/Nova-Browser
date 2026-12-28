package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserEngineStateHubTest {
    @Test fun duplicateNativeStartForSameLoadingDocumentDoesNotAdvanceGeneration() {
        val hub = BrowserEngineStateHub(EngineType.CEFRIUM)
        hub.navigationStarted("https://example.com")
        val generation = hub.snapshot.documentGeneration
        hub.navigationStarted("https://example.com")
        assertEquals(generation, hub.snapshot.documentGeneration)
        assertTrue(hub.snapshot.isLoading)
    }

    @Test fun sameUrlReloadAfterFinishAdvancesGeneration() {
        val hub = BrowserEngineStateHub(EngineType.GECKO)
        hub.navigationStarted("https://example.com")
        hub.navigationFinished("https://example.com")
        hub.navigationStarted("https://example.com")
        assertEquals(2L, hub.snapshot.documentGeneration)
    }

    @Test fun observerReceivesSnapshotsAndCanUnsubscribe() {
        val hub = BrowserEngineStateHub(EngineType.GECKO)
        val generations = mutableListOf<Long>()
        val subscription = hub.observe { generations += it.documentGeneration }
        hub.navigationStarted("https://example.com")
        subscription.close()
        hub.navigationFinished("https://example.com")
        assertEquals(listOf(0L, 1L), generations)
    }

    @Test fun errorAndHistoryArePublishedAsStructuredState() {
        val hub = BrowserEngineStateHub(EngineType.CEFRIUM)
        hub.historyChanged(true, false)
        hub.navigationFailed("https://example.com", BrowserEngineError(
            BrowserEngineErrorKind.NETWORK, "https://example.com", "offline", true
        ))
        assertTrue(hub.snapshot.canGoBack)
        assertFalse(hub.snapshot.canGoForward)
        assertFalse(hub.snapshot.isLoading)
        assertNotNull(hub.snapshot.error)
        assertEquals(BrowserEngineErrorKind.NETWORK, hub.snapshot.error?.kind)
    }

    @Test fun closeRejectsLateNativeCallbacks() {
        val hub = BrowserEngineStateHub(EngineType.GECKO)
        hub.navigationStarted("https://example.com")
        hub.close()
        val closed = hub.snapshot
        hub.navigationStarted("https://other.example")
        hub.titleChanged("late title")
        hub.navigationFailed(null, BrowserEngineError(BrowserEngineErrorKind.UNKNOWN, null, "late"))
        assertTrue(hub.snapshot.isClosed)
        assertEquals(closed, hub.snapshot)
    }
    @Test fun staleCompletionFromPreviousUrlCannotFinishCurrentNavigation() {
        val hub = BrowserEngineStateHub(EngineType.CEFRIUM)
        hub.navigationStarted("https://first.example")
        hub.navigationFinished("https://first.example")
        hub.navigationStarted("https://second.example")
        hub.navigationFinished("https://first.example")
        assertEquals("https://second.example", hub.snapshot.url)
        assertTrue(hub.snapshot.isLoading)
    }

    @Test fun sameDocumentUrlChangeDoesNotStartNewNavigation() {
        val hub = BrowserEngineStateHub(EngineType.CEFRIUM)
        hub.navigationStarted("https://example.com/one")
        val generation = hub.snapshot.documentGeneration
        hub.navigationFinished("https://example.com/one")
        hub.urlChanged("https://example.com/two")
        assertEquals(generation, hub.snapshot.documentGeneration)
        assertFalse(hub.snapshot.isLoading)
        assertEquals("https://example.com/two", hub.snapshot.url)
    }

    @Test fun operationCancellationIsIdempotent() {
        var cancelCalls = 0
        val operation = BrowserEngineOperation { cancelCalls += 1; true }
        assertTrue(operation.cancel())
        assertFalse(operation.cancel())
        assertTrue(operation.isCancelled)
        assertEquals(1, cancelCalls)
    }

}
