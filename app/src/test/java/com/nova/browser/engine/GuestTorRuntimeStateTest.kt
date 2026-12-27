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


class GuestTorStartupAttemptTest {
    @Test fun startupSuccessIsTerminalAndCurrentUntilCancelled() {
        val attempt = GuestTorStartupAttempt(7)
        assertTrue(attempt.isRunning())
        assertTrue(attempt.markReady())
        assertEquals(GuestTorStartupAttemptResult.READY, attempt.outcome())
        assertTrue(attempt.isCurrent())
        assertFalse(attempt.isRunning())
        assertTrue(attempt.cancel())
        assertEquals(GuestTorStartupAttemptResult.CANCELLED, attempt.outcome())
        assertFalse(attempt.isCurrent())
    }
    @Test fun cancellationIsTerminalAndCannotBeOverwrittenByLateSuccessOrFailure() {
        val attempt = GuestTorStartupAttempt(8)
        assertTrue(attempt.cancel())
        assertFalse(attempt.markReady())
        assertFalse(attempt.fail())
        assertEquals(GuestTorStartupAttemptResult.CANCELLED, attempt.outcome())
    }
    @Test fun repeatedStartUsesOneAttemptAndRetryGetsANewGeneration() {
        val first = GuestTorStartupAttempt(9)
        assertTrue(first.isRunning())
        assertTrue(first.fail())
        val retry = GuestTorStartupAttempt(10)
        assertTrue(retry.isRunning())
        assertEquals(9L, first.generation)
        assertEquals(10L, retry.generation)
    }
    @Test fun startupFailureIsTerminalAndRetryIsIndependent() {
        val failed = GuestTorStartupAttempt(11)
        assertTrue(failed.fail())
        assertFalse(failed.isCurrent())
        assertFalse(failed.markReady())
        val retry = GuestTorStartupAttempt(12)
        assertTrue(retry.markReady())
    }
    @Test fun staleAttemptCannotChangeReplacementGeneration() {
        val old = GuestTorStartupAttempt(13)
        val current = GuestTorStartupAttempt(14)
        old.cancel()
        assertFalse(old.markReady())
        assertTrue(current.isRunning())
        assertEquals(GuestTorStartupAttemptResult.RUNNING, current.outcome())
    }
    @Test(timeout = 3_000) fun cancellationInterruptsOwnedStartupWork() {
        val attempt = GuestTorStartupAttempt(15)
        val started = java.util.concurrent.CountDownLatch(1)
        val interrupted = java.util.concurrent.CountDownLatch(1)
        val task = java.util.concurrent.FutureTask<Unit> {
            started.countDown()
            try {
                java.util.concurrent.CountDownLatch(1).await()
            } catch (_: InterruptedException) {
                interrupted.countDown()
                throw java.util.concurrent.CancellationException()
            }
        }
        assertTrue(attempt.attach(task))
        Thread(task, "GuestTorStartupAttemptTest").apply { isDaemon = true; start() }
        assertTrue(started.await(1, java.util.concurrent.TimeUnit.SECONDS))
        assertTrue(attempt.cancel())
        assertTrue("Owned startup work was not interrupted", interrupted.await(1, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(GuestTorStartupAttemptResult.CANCELLED, attempt.outcome())
    }
    @Test fun timeoutAndServiceDestructionAreTerminalCancellation() {
        val timedOut = GuestTorStartupAttempt(16)
        assertTrue(timedOut.cancel())
        val destroyed = GuestTorStartupAttempt(17)
        assertTrue(destroyed.cancel())
        assertEquals(GuestTorStartupAttemptResult.CANCELLED, timedOut.outcome())
        assertEquals(GuestTorStartupAttemptResult.CANCELLED, destroyed.outcome())
    }
}
