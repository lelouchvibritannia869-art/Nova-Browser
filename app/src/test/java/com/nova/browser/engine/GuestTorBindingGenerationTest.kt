package com.nova.browser.engine

import org.junit.Assert.assertEquals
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
    fun concurrentStartStopAndReconnectGenerationsAreUniqueAndMonotonic() {
        val generation = GuestTorBindingGeneration()
        val values = java.util.concurrent.ConcurrentLinkedQueue<Long>()
        val start = java.util.concurrent.CountDownLatch(1)
        val workers = (1..12).map {
            Thread {
                start.await()
                repeat(50) { values.add(generation.advance()) }
            }.apply { start() }
        }
        start.countDown()
        workers.forEach { it.join(2_000) }
        assertFalse(workers.any { it.isAlive })
        assertEquals(600, values.size)
        assertEquals(600, values.toSet().size)
        assertEquals(600L, generation.current())
        values.forEach { token ->
            if (token != 600L) assertFalse(generation.isCurrent(token))
        }
    }

    @Test
    fun concurrentRuntimeStartAllowsOnlyOneServiceOwner() {
        val state = GuestTorRuntimeState()
        val start = java.util.concurrent.CountDownLatch(1)
        val accepted = java.util.concurrent.atomic.AtomicInteger()
        val workers = (1..16).map {
            Thread {
                start.await()
                if (state.beginStart()) accepted.incrementAndGet()
            }.apply { start() }
        }
        start.countDown()
        workers.forEach { it.join(1_000) }
        assertFalse(workers.any { it.isAlive })
        assertEquals(1, accepted.get())
        assertEquals(GuestTorRuntimePhase.STARTING, state.phase)
    }


    @Test
    fun cancelledStartupAttemptCannotPublishReadyOrRetainWorker() {
        val attempt = GuestTorStartupAttempt(41)
        val task = java.util.concurrent.FutureTask<Unit> { Unit }
        assertTrue(attempt.attach(task))
        assertTrue(attempt.cancel())
        assertTrue(task.isCancelled)
        assertFalse(attempt.markReady())
        assertFalse(attempt.isCurrent())
        assertEquals(GuestTorStartupAttemptResult.CANCELLED, attempt.outcome())
    }

    @Test
    fun concurrentStartupCancellationAndFailureHaveOneTerminalWinner() {
        val attempt = GuestTorStartupAttempt(42)
        val start = java.util.concurrent.CountDownLatch(1)
        val results = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
        val cancel = Thread { start.await(); results += attempt.cancel() }
        val fail = Thread { start.await(); results += attempt.fail() }
        cancel.start()
        fail.start()
        start.countDown()
        cancel.join(1_000)
        fail.join(1_000)
        assertFalse(cancel.isAlive)
        assertFalse(fail.isAlive)
        assertEquals(1, results.count { it })
        assertTrue(attempt.outcome() == GuestTorStartupAttemptResult.CANCELLED ||
            attempt.outcome() == GuestTorStartupAttemptResult.FAILED)
        assertFalse(attempt.isCurrent())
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
