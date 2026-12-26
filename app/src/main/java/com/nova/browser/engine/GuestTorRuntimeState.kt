package com.nova.browser.engine

import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicReference

/**
 * Testable lifecycle for the embedded Guest Tor runtime.
 *
 * READY is reachable only after the controller has completed a Tor exit probe;
 * a TorService STATUS_ON broadcast advances only to the bootstrap/verification
 * portion of the lifecycle and is never sufficient on its own.
 */
internal enum class GuestTorRuntimePhase {
    STOPPED,
    STARTING,
    BOOTSTRAPPING,
    VERIFYING,
    READY,
    STOPPING,
    FAILED
}

internal class GuestTorRuntimeState {
    private val lock = Any()

    @Volatile
    private var currentPhase = GuestTorRuntimePhase.STOPPED

    val phase: GuestTorRuntimePhase get() = currentPhase

    fun beginStart(): Boolean = synchronized(lock) {
        if (currentPhase != GuestTorRuntimePhase.STOPPED &&
            currentPhase != GuestTorRuntimePhase.FAILED
        ) {
            false
        } else {
            currentPhase = GuestTorRuntimePhase.STARTING
            true
        }
    }

    fun markBootstrapping(): Boolean = transition(
        from = GuestTorRuntimePhase.STARTING,
        to = GuestTorRuntimePhase.BOOTSTRAPPING
    )

    fun beginVerification(): Boolean = transition(
        from = GuestTorRuntimePhase.BOOTSTRAPPING,
        to = GuestTorRuntimePhase.VERIFYING
    )

    fun markReady(): Boolean = transition(
        from = GuestTorRuntimePhase.VERIFYING,
        to = GuestTorRuntimePhase.READY
    )

    /** Returns true only for the first transition into FAILED. */
    fun markFailed(): Boolean = synchronized(lock) {
        if (currentPhase == GuestTorRuntimePhase.FAILED ||
            currentPhase == GuestTorRuntimePhase.STOPPING ||
            currentPhase == GuestTorRuntimePhase.STOPPED
        ) {
            false
        } else {
            currentPhase = GuestTorRuntimePhase.FAILED
            true
        }
    }

    fun beginStop(): Boolean = synchronized(lock) {
        if (currentPhase == GuestTorRuntimePhase.STOPPED) {
            false
        } else {
            currentPhase = GuestTorRuntimePhase.STOPPING
            true
        }
    }

    fun markStopped() {
        synchronized(lock) {
            currentPhase = GuestTorRuntimePhase.STOPPED
        }
    }

    private fun transition(from: GuestTorRuntimePhase, to: GuestTorRuntimePhase): Boolean =
        synchronized(lock) {
            if (currentPhase != from) {
                false
            } else {
                currentPhase = to
                true
            }
        }
}


/** Terminal outcome and cancellable work owner for one Guest Tor startup generation. */
internal enum class GuestTorStartupAttemptResult { RUNNING, READY, CANCELLED, FAILED }

internal class GuestTorStartupAttempt(val generation: Long) {
    private val result = AtomicReference(GuestTorStartupAttemptResult.RUNNING)
    private val task = AtomicReference<Future<*>?>()
    fun isRunning(): Boolean = result.get() == GuestTorStartupAttemptResult.RUNNING
    fun isCurrent(): Boolean = result.get() == GuestTorStartupAttemptResult.RUNNING ||
        result.get() == GuestTorStartupAttemptResult.READY
    fun markReady(): Boolean = result.compareAndSet(GuestTorStartupAttemptResult.RUNNING, GuestTorStartupAttemptResult.READY)
    fun attach(work: Future<*>): Boolean {
        if (!isRunning()) { work.cancel(true); return false }
        task.set(work)
        if (!isRunning()) {
            if (task.compareAndSet(work, null)) work.cancel(true)
            return false
        }
        return true
    }
    fun cancel(): Boolean = finish(GuestTorStartupAttemptResult.CANCELLED)
    fun fail(): Boolean = finish(GuestTorStartupAttemptResult.FAILED)
    private fun finish(terminal: GuestTorStartupAttemptResult): Boolean {
        while (true) {
            val previous = result.get()
            if (previous == GuestTorStartupAttemptResult.CANCELLED || previous == GuestTorStartupAttemptResult.FAILED) return false
            if (result.compareAndSet(previous, terminal)) {
                task.getAndSet(null)?.cancel(true)
                return true
            }
        }
    }
    fun outcome(): GuestTorStartupAttemptResult = result.get()
}
