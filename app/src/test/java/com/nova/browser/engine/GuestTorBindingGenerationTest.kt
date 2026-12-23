package com.nova.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestTorBindingGenerationTest {
    @Test
    fun retiredWorkerCannotClaimVerificationForReplacementBinding() {
        val generation = GuestTorBindingGeneration()
        val state = GuestTorRuntimeState()
        val retiredGeneration = generation.advance()

        assertTrue(state.beginStart())
        assertTrue(state.markBootstrapping())
        assertTrue(generation.runIfCurrent(retiredGeneration) { state.beginVerification() })
        assertTrue(state.markFailed())

        val replacementGeneration = generation.advance()
        assertTrue(state.beginStart())
        assertTrue(state.markBootstrapping())

        assertFalse(generation.runIfCurrent(retiredGeneration) { state.beginVerification() })
        assertTrue(generation.runIfCurrent(replacementGeneration) { state.beginVerification() })
    }

    @Test
    fun queuedDisconnectNotificationIsStaleAfterRetryAdvancesGeneration() {
        val generation = GuestTorBindingGeneration()
        val disconnectGeneration = generation.advance()

        assertTrue(generation.isCurrent(disconnectGeneration))
        generation.advance()

        assertFalse(generation.isCurrent(disconnectGeneration))
    }
}
