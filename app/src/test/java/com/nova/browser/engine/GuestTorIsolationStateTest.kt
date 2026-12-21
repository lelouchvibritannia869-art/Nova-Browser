package com.nova.browser.engine

import org.junit.Assert.assertFalse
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

        assertFalse(state.resetAfterVerifiedRecovery())
        assertTrue(state.beginLoss(closing = false))
        assertTrue(state.resetAfterVerifiedRecovery())
        assertFalse(state.torLost)
        assertFalse(state.torLossHandled)
        assertFalse(state.guestNavigationSuspended)
        assertFalse(state.resetAfterVerifiedRecovery())
    }
}
