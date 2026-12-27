package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class GuestTorSiteNavigationLifecycleTest {
    private class FakeRelay {
        var next = 0L
        var pending: Long? = null
        val committed = mutableListOf<Long>()
        val cancelled = mutableListOf<Long>()
        fun begin(uri: String, redirect: Boolean): GuestTorNavigationStart {
            if (uri == "about:blank") return GuestTorNavigationStart(true, pending)
            if (uri == "https://a.example/reload" && !redirect) {
                return GuestTorNavigationStart(true, null)
            }
            if (redirect && pending != null) {
                val token = ++next
                pending = token
                return GuestTorNavigationStart(true, token)
            }
            val token = ++next
            pending = token
            return GuestTorNavigationStart(true, token)
        }
        fun commit(token: Long?): Boolean {
            if (token == null || pending != token) return false
            committed += token
            pending = null
            return true
        }
        fun cancel(token: Long?): Boolean {
            if (token == null || pending != token) return false
            cancelled += token
            pending = null
            return true
        }
    }
    private fun tracker(fake: FakeRelay) = GuestTorSiteNavigationLifecycle(fake::begin, fake::commit, fake::cancel)

    @Test fun aboutBlankReusesTheUnstartedPendingTokenWithoutCancellingIt() {
        val fake = FakeRelay()
        val flow = tracker(fake)
        assertTrue(flow.onLoadRequest("https://a.example/start", false))
        val pendingToken = requireNotNull(fake.pending)
        assertTrue(flow.onLoadRequest("about:blank", false))
        assertTrue(fake.cancelled.isEmpty())
        assertEquals(1, flow.pendingCountForTests())
        flow.onPageStart("about:blank")
        assertTrue(flow.onPageStop(true))
        assertEquals(listOf(pendingToken), fake.committed)
    }

    @Test fun rapidNavigationCannotCommitAnOlderAttempt() {
        val fake = FakeRelay()
        val flow = tracker(fake)
        assertTrue(flow.onLoadRequest("https://a.example/", false))
        flow.onPageStart("https://a.example/")
        assertTrue(flow.onLoadRequest("https://b.example/", false))
        flow.onPageStart("https://b.example/")
        flow.onPageStop(false)
        flow.onPageStop(true)
        assertEquals(listOf(2L), fake.committed)
        // The older token was already superseded, so its late stop cannot cancel
        // the active relay transaction.
        assertTrue(fake.cancelled.isEmpty())
    }

    @Test fun redirectExtendsCurrentNavigationAndCommitsFinalDocument() {
        val fake = FakeRelay()
        val flow = tracker(fake)
        assertTrue(flow.onLoadRequest("https://a.example/start", false))
        assertTrue(flow.onLoadRequest("https://b.example/final", true, "https://a.example/start"))
        flow.onLocationChange("https://b.example/final")
        assertTrue(fake.committed.isEmpty())
        flow.onPageStart("https://b.example/final")
        assertTrue(fake.committed.isEmpty())
        flow.onPageStop(true)
        assertEquals(listOf(2L), fake.committed)
    }


    @Test fun staleRedirectCannotAttachToAnUnrelatedNewNavigation() {
        val fake = FakeRelay()
        val flow = tracker(fake)
        flow.onLoadRequest("https://a.example/start", false)
        flow.onLoadRequest("https://b.example/current", false)
        flow.onLoadRequest("https://c.example/stale-redirect", true, "https://old.example/source")
        flow.onPageStart("https://c.example/stale-redirect")
        flow.onPageStop(true)
        assertEquals(listOf(3L), fake.committed)
        assertEquals(0, flow.pendingCountForTests())
    }


    @Test fun crossSiteRedirectAfterSameSiteReloadStillCommitsNewIdentity() {
        val fake = FakeRelay()
        val flow = tracker(fake)
        assertTrue(flow.onLoadRequest("https://a.example/reload", false))
        assertTrue(flow.onLoadRequest("https://b.example/final", true, "https://a.example/reload"))
        flow.onPageStart("https://b.example/final")
        assertTrue(flow.onPageStop(true))
        assertEquals(listOf(1L), fake.committed)
    }

    @Test fun failedNavigationRollsBackOnlyItsOwnToken() {
        val fake = FakeRelay()
        val flow = tracker(fake)
        flow.onLoadRequest("https://a.example/", false)
        assertTrue(flow.onLoadError("https://a.example/"))
        assertEquals(listOf(1L), fake.cancelled)
    }

    @Test fun cancellationOfOldNavigationCannotCancelNewNavigation() {
        val fake = FakeRelay()
        val flow = tracker(fake)
        flow.onLoadRequest("https://a.example/", false)
        flow.onLoadRequest("https://b.example/", false)
        assertFalse(flow.onLoadError("https://a.example/"))
        assertEquals(2L, fake.pending)
    }

    @Test fun downloadCancelsMatchingPendingDocumentOnly() {
        val fake = FakeRelay()
        val flow = tracker(fake)
        flow.onLoadRequest("https://download.example/file", false)
        assertTrue(flow.onDownload("https://download.example/file"))
        assertEquals(listOf(1L), fake.cancelled)
    }


    @Test fun rapidSameUrlNavigationsKeepOldPageStopFromCommittingNewToken() {
        val fake = FakeRelay()
        val flow = tracker(fake)
        flow.onLoadRequest("https://same.example/page", false)
        flow.onPageStart("https://same.example/page")
        flow.onLoadRequest("https://same.example/page", false)
        flow.onPageStart("https://same.example/page")
        flow.onPageStop(false)
        flow.onPageStop(true)
        assertEquals(listOf(2L), fake.committed)
        assertTrue(fake.cancelled.isEmpty())
    }

    @Test fun latePageStartFromSupersededUnstartedNavigationIsIgnored() {
        val fake = FakeRelay()
        val flow = tracker(fake)
        flow.onLoadRequest("https://same.example/old", false)
        flow.onLoadRequest("https://same.example/new", false)
        flow.onPageStart("https://same.example/old")
        flow.onPageStart("https://same.example/new")
        flow.onPageStop(true)
        assertEquals(listOf(2L), fake.committed)
    }


    @Test fun latePageStopAfterLoadErrorCannotConsumeNewDocument() {
        val fake = FakeRelay()
        val flow = tracker(fake)
        flow.onLoadRequest("https://a.example/failed", false)
        flow.onPageStart("https://a.example/failed")
        assertTrue(flow.onLoadError("https://a.example/failed"))
        flow.onLoadRequest("https://b.example/current", false)
        flow.onPageStart("https://b.example/current")
        assertFalse(flow.onPageStop(false))
        assertTrue(flow.onPageStop(true))
        assertEquals(listOf(2L), fake.committed)
        assertEquals(listOf(1L), fake.cancelled)
    }

    @Test fun staleSameSiteCallbackCannotMatchNewPathOrQuery() {
        val fake = FakeRelay()
        val flow = tracker(fake)
        flow.onLoadRequest("https://same.example/old", false)
        flow.onLoadRequest("https://same.example/new", false)
        assertFalse(flow.onLoadError("https://same.example/old?stale=1"))
        assertEquals(2L, fake.pending)
    }

    @Test fun concurrentNavigationAndFailureEventsRemainSerialized() {
        val fake = FakeRelay()
        val flow = tracker(fake)
        val ready = CountDownLatch(2)
        val go = CountDownLatch(1)
        val first = Thread {
            ready.countDown()
            go.await()
            flow.onLoadRequest("https://a.example/", false)
        }
        val second = Thread {
            ready.countDown()
            go.await()
            flow.onLoadRequest("https://b.example/", false)
        }
        first.start()
        second.start()
        assertTrue(ready.await(2, TimeUnit.SECONDS))
        go.countDown()
        first.join(2_000)
        second.join(2_000)
        assertEquals(1, flow.pendingCountForTests())
        assertTrue(fake.pending != null)
    }
}
