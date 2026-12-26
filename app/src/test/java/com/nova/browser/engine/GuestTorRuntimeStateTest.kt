package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestTorRuntimeStateTest {
    @Test
    fun readyRequiresBootstrapAndVerificationTransitions() {
        val state = GuestTorRuntimeState()

        assertEquals(GuestTorRuntimePhase.STOPPED, state.phase)
        assertFalse(state.beginVerification())
        assertFalse(state.markReady())

        assertTrue(state.beginStart())
        assertEquals(GuestTorRuntimePhase.STARTING, state.phase)
        assertFalse(state.beginStart())

        assertTrue(state.markBootstrapping())
        assertEquals(GuestTorRuntimePhase.BOOTSTRAPPING, state.phase)
        assertFalse(state.markReady())

        assertTrue(state.beginVerification())
        assertEquals(GuestTorRuntimePhase.VERIFYING, state.phase)
        assertTrue(state.markReady())
        assertEquals(GuestTorRuntimePhase.READY, state.phase)
    }

    @Test
    fun failedProbeCannotBePromotedToReady() {
        val state = GuestTorRuntimeState()
        assertTrue(state.beginStart())
        assertTrue(state.markBootstrapping())
        assertTrue(state.beginVerification())

        assertTrue(state.markFailed())
        assertFalse(state.markFailed())
        assertFalse(state.markReady())
        assertEquals(GuestTorRuntimePhase.FAILED, state.phase)
    }

    @Test
    fun serviceLossMovesReadyRuntimeToFailedOnlyOnce() {
        val state = GuestTorRuntimeState()
        assertTrue(state.beginStart())
        assertTrue(state.markBootstrapping())
        assertTrue(state.beginVerification())
        assertTrue(state.markReady())

        assertTrue(state.markFailed())
        assertFalse(state.markFailed())
        assertEquals(GuestTorRuntimePhase.FAILED, state.phase)
    }

    @Test
    fun explicitStopReturnsRuntimeToStoppedAndAllowsFreshStart() {
        val state = GuestTorRuntimeState()
        assertTrue(state.beginStart())
        assertTrue(state.markBootstrapping())
        assertTrue(state.beginStop())
        assertEquals(GuestTorRuntimePhase.STOPPING, state.phase)

        state.markStopped()
        assertEquals(GuestTorRuntimePhase.STOPPED, state.phase)
        assertTrue(state.beginStart())
    }

    @Test
    fun failedRuntimeCanBeRetriedButActiveRuntimeCannotBeStartedTwice() {
        val state = GuestTorRuntimeState()
        assertTrue(state.beginStart())
        assertTrue(state.markFailed())

        assertTrue(state.beginStart())
        assertFalse(state.beginStart())
        assertEquals(GuestTorRuntimePhase.STARTING, state.phase)
    }

    @Test
    fun stopAndLateCallbacksCannotPromoteRuntimeToReady() {
        val state = GuestTorRuntimeState()
        assertTrue(state.beginStart())
        assertTrue(state.markBootstrapping())
        assertTrue(state.beginVerification())
        assertTrue(state.beginStop())

        assertFalse(state.markReady())
        state.markStopped()
        assertEquals(GuestTorRuntimePhase.STOPPED, state.phase)
    }
}
