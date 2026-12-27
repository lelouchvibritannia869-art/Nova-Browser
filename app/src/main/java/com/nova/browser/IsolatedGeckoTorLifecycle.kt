package com.nova.browser

import android.widget.Toast
import com.nova.browser.ai.BrowserAgentActionResult
import com.nova.browser.engine.*
import java.util.concurrent.Executors

/** Guest Tor lifecycle and fail-closed recovery coordination.
 * It never owns the Gecko runtime; it asks the Activity to release its resources.
 */
internal fun IsolatedGeckoActivity.startTor() {
    torController?.start() ?: fail("Guest Tor controller is unavailable.")
}

internal fun IsolatedGeckoActivity.stopTor() {
    torController?.stop()
}

/**
 * Dedicated thread-safe Tor-loss handler for Guest mode.
 *
 * On unexpected Tor loss this immediately suspends Guest navigation and
 * network activity, deactivates the Gecko session, cancels in-flight Guest
 * network operations, prevents downloads and AI requests, and closes the
 * Guest runtime when safe suspension cannot be guaranteed. It never allows
 * a direct network fallback. Restoration requires a fresh Tor bootstrap and
 * IsTor=true verification.
 *
 * Must not be implemented by simply calling onDestroy() from a receiver.
 */
internal fun IsolatedGeckoActivity.handleTorLoss(reason: String) {
    if (!guestTorIsolationState.beginLoss(closing)) return

    runOnUiThread {
        status.text = "Guest · Tor lost"
        Toast.makeText(this,
            "Tor connection lost ($reason). Direct fallback is disabled. Guest browsing suspended.",
            Toast.LENGTH_LONG).show()

        suspendGuestNavigationAndNetwork()
        cancelInFlightGuestNetworkOperations()

        // Deactivate the Gecko session and close the Guest runtime so no
        // network activity can continue over a non-Tor path.
        deactivateGeckoSession()
        closeGuestRuntimeIfUnsafe()

        // Offer an explicit recovery retry. Retry re-boots Tor, verifies
        // the SOCKS exit and IsTor=true, then restores Guest navigation
        // only after a genuinely verified recovery.
        fail("Tor connection was lost ($reason).", retry = { stopTor(); startTor() })
    }

    infoGuestTorLoss(reason)
}

internal fun IsolatedGeckoActivity.infoGuestTorLoss(reason: String) {
    // No-op hook kept for future structured logging; intentionally does not
    // write secrets or credentials.
}

internal fun IsolatedGeckoActivity.suspendGuestNavigationAndNetwork() {
    runOnUiThread {
        web.isEnabled = false
        address.isEnabled = false
    }
}

internal fun IsolatedGeckoActivity.deactivateGeckoSession() {
    runOnUiThread {
        session?.let { s ->
            s.setActive(false)
        }
        runCatching { web.releaseSession() }
    }
}

/**
 * Cancels in-flight Guest network-dependent work without permanently
 * shutting down the executors the recovery path expects to reuse.
 *
 * - Cancels the active AI planning token and the active runtime task.
 * - Increments the agent task generation so stale callbacks are ignored.
 * - Abandons pending downloads and exports.
 * - Dismisses the active progress dialog and clears active-task state.
 * - Does NOT shut down [agentExecutor] / [downloadExecutor]; recovery
 *   recreates them only if they were shut down elsewhere.
 */
internal fun IsolatedGeckoActivity.cancelInFlightGuestNetworkOperations() {
    // Cancel the active AI task (planning token, runtime task, dialog,
    // state) and bump the generation to invalidate stale callbacks.
    cancelAgentTask()
    // Belt and suspenders: clear any remaining pending download/export.
    pendingAgentDownload?.let { it.abandon();
        runCatching { it.copyTask.getAndSet(null)?.cancel(true); it.networkCall.getAndSet(null)?.cancel() } }
    pendingAgentDownload = null
    pendingExport?.let { it.file.delete(); it.waiter?.abandon() }
    pendingExport = null
}

internal fun IsolatedGeckoActivity.closeGuestRuntimeIfUnsafe() {
    // Session teardown and runtime release must run in the same UI-thread
    // operation. runOnUiThread may enqueue the block when called off-thread;
    // releasing the runtime outside it could otherwise race session.close().
    runOnUiThread {
        val closingRuntime = runtime
        val closingProfileDir = isolatedProfileDir
        val closingTorConfigFile = torConfigFile

        session?.let { currentSession ->
            GeckoFirewallBridge.unregisterSession(currentSession)
            GeckoPageReaderBridge.cancelRequestsForOwner(pageReaderOwnerId)
            GeckoPageReaderBridge.unregisterSession(currentSession)
            runCatching { currentSession.close() }
        }
        session = null

        geckoRuntimeOwner.release(closingRuntime, closingProfileDir, closingTorConfigFile)
        if (runtime === closingRuntime) runtime = null
        runtimeStarted = false
        if (isolatedProfileDir === closingProfileDir) isolatedProfileDir = null
        if (torConfigFile === closingTorConfigFile) torConfigFile = null
        agentEngineAdapter = null
    }
}

/**
 * Resets the Tor-loss fail-closed state only after a genuinely verified
 * Tor recovery. Restores Guest navigation and control state.
 *
 * Reset is gated on [guestTorIsolationState]
 * so a fresh start (not in loss) is a no-op and a previous failure cannot
 * be mistaken for a recovery. The enabled state of existing controls is
 * restored here only after verification succeeds; their appearance and
 * layout are unchanged.
 */
internal fun IsolatedGeckoActivity.resetGuestTorStateAfterVerifiedRecovery(verifiedExit: VerifiedGuestTorExit) {
    val wasInLoss = guestTorIsolationState.resetAfterVerifiedRecovery(verifiedExit)
    if (wasInLoss) {
        runOnUiThread {
            web.isEnabled = true
            address.isEnabled = true
            status.text = "Guest · Tor"
        }
        ensureExecutorsRunning()
    }
}

internal fun IsolatedGeckoActivity.ensureExecutorsRunning() {
    synchronized(executorStateLock) {
        if (agentExecutor.isShutdown) agentExecutor = Executors.newSingleThreadExecutor()
        if (downloadExecutor.isShutdown) downloadExecutor = Executors.newSingleThreadExecutor()
    }
}

