package com.nova.browser.engine

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestTorIsolationStateTest {
    @Test
    fun firstLossSuspendsGuestAndDuplicateLossIsIgnored() {
        val state = GuestTorIsolationState()

        assertTrue(state.beginLoss(closing = false))
        assertTrue(state.torLost)
        assertTrue(state.torLossHandled)
        assertTrue(state.guestNavigationSuspended)
        assertFalse(state.beginLoss(closing = false))
    }

    @Test
    fun closingActivityDoesNotStartAnotherLossTransition() {
        val state = GuestTorIsolationState()

        assertFalse(state.beginLoss(closing = true))
        assertFalse(state.torLost)
        assertFalse(state.guestNavigationSuspended)
    }

    @Test
    fun onlyVerifiedRecoveryResetsTheFailClosedState() {
        val state = GuestTorIsolationState()

        assertFalse(state.resetAfterVerifiedRecovery(VerifiedGuestTorExit(9050)))
        assertTrue(state.beginLoss(closing = false))
        assertTrue(state.resetAfterVerifiedRecovery(VerifiedGuestTorExit(9050)))
        assertFalse(state.torLost)
        assertFalse(state.torLossHandled)
        assertFalse(state.guestNavigationSuspended)
        assertFalse(state.resetAfterVerifiedRecovery(VerifiedGuestTorExit(9050)))
    }

    @Test
    fun invalidRecoveryPortsCannotResumeGuestNavigation() {
        val state = GuestTorIsolationState()
        assertTrue(state.beginLoss(closing = false))

        assertThrows(IllegalArgumentException::class.java) { VerifiedGuestTorExit(0) }
        assertThrows(IllegalArgumentException::class.java) { VerifiedGuestTorExit(65_536) }

        assertTrue(state.torLost)
        assertTrue(state.torLossHandled)
        assertTrue(state.guestNavigationSuspended)
    }

    @Test
    fun concurrentLossNotificationsOnlyApplyOneTransition() {
        val state = GuestTorIsolationState()
        val start = CountDownLatch(1)
        val finished = CountDownLatch(12)
        val accepted = AtomicInteger(0)

        repeat(12) {
            Thread {
                try {
                    start.await()
                    if (state.beginLoss(closing = false)) accepted.incrementAndGet()
                } finally {
                    finished.countDown()
                }
            }.start()
        }

        start.countDown()
        assertTrue(finished.await(5, TimeUnit.SECONDS))
        assertEquals(1, accepted.get())
        assertTrue(state.torLost)
        assertTrue(state.guestNavigationSuspended)
    }
}
