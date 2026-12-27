package com.nova.browser.engine

import net.freehaven.tor.control.EventHandler
import net.freehaven.tor.control.TorControlConnection
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** A privacy-minimal snapshot of the embedded Tor control protocol state. */
internal data class GuestTorControlSnapshot(
    val bootstrapSummary: String = "Waiting for Tor status",
    val circuitCount: Int = 0,
    val builtCircuits: Int = 0,
    val activeStreams: Int = 0,
    val connectedRelays: Int = 0,
    val circuitEstablished: Boolean = false,
)

internal data class GuestTorControlRefreshSnapshot(
    val circuits: Set<String>,
    val streams: Set<String>,
    val relays: Set<String>,
)

/** Tracks event IDs only while a baseline refresh is in flight. */
internal class GuestTorControlRefreshTracker {
    private var refreshing = false
    private val circuits = HashSet<String>()
    private val streams = HashSet<String>()
    private val relays = HashSet<String>()

    fun begin() {
        refreshing = true
        clear()
    }

    fun recordCircuit(id: String) { if (refreshing) circuits.add(id) }
    fun recordStream(id: String) { if (refreshing) streams.add(id) }
    fun recordRelay(id: String) { if (refreshing) relays.add(id) }

    fun finish(): GuestTorControlRefreshSnapshot {
        val result = GuestTorControlRefreshSnapshot(circuits.toSet(), streams.toSet(), relays.toSet())
        refreshing = false
        clear()
        return result
    }

    fun cancel() {
        refreshing = false
        clear()
    }

    private fun clear() {
        circuits.clear()
        streams.clear()
        relays.clear()
    }
}


/** Reconciles a GETINFO baseline without discarding live entries omitted by that snapshot. */
internal fun replaceGuestTorControlStates(
    target: ConcurrentHashMap<String, String>,
    raw: String,
    newer: Set<String>,
) {
    val baseline = LinkedHashMap<String, String>()
    raw.lineSequence().map(String::trim).filter(String::isNotEmpty).forEach { line ->
        val parts = line.split(' ', limit = 3)
        if (parts.size >= 2) baseline[parts[0]] = parts[1]
    }

    // Keep entries present in the complete baseline and entries changed by an
    // event while GETINFO was in flight. Drop only entries absent from both.
    target.keys.removeIf { id -> id !in baseline && id !in newer }
    baseline.forEach { (id, status) ->
        if (id !in newer) {
            if (status == "CLOSED" || status == "FAILED") target.remove(id)
            else target[id] = status
        }
    }
}

/**
 * Uses the authenticated control connection owned by Guardian Project TorService.
 * It never creates a second Tor daemon or exposes the control socket outside the app.
 */
internal class GuestTorControlCoordinator(
    private val connection: TorControlConnection,
    private val commandTimeoutMs: Long = COMMAND_TIMEOUT_MS,
    private val onConnectionFailure: (Throwable) -> Unit = {},
) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val started = AtomicBoolean(false)
    private val commandChannelFailed = AtomicBoolean(false)
    private val connectionFailureReported = AtomicBoolean(false)
    private val commandThread = AtomicReference<Thread?>()
    private val commands = Executors.newSingleThreadExecutor { task ->
        Thread(task, "Nova-Guest-Tor-Control").apply { isDaemon = true }
    }
    private val circuits = ConcurrentHashMap<String, String>()
    private val streams = ConcurrentHashMap<String, String>()
    private val relays = ConcurrentHashMap<String, String>()
    private val current = AtomicReference(GuestTorControlSnapshot())
    private val stateLock = Any()
    private val refreshTracker = GuestTorControlRefreshTracker()
    private val startupCancellation = AtomicReference<AtomicBoolean?>()
    private val startupInProgress = AtomicBoolean(false)
    private val activeEventHandler = AtomicReference<Any?>()
    private val startupThread = AtomicReference<Thread?>()

    val snapshot: GuestTorControlSnapshot get() = current.get()
    val isAvailable: Boolean get() = started.get() && !closed.get() && !commandChannelFailed.get()

    /**
     * jtorctl waits for replies without a timeout, so initialization runs on its own
     * thread and is interrupted if Tor does not answer in time.
     */
    fun start(timeoutMs: Long = START_TIMEOUT_MS, refreshInitialSnapshot: Boolean = true): Boolean {
        if (closed.get()) return false
        if (started.get()) return true
        if (!startupInProgress.compareAndSet(false, true)) return false
        if (startupThread.get()?.isAlive == true) {
            startupInProgress.set(false)
            return false
        }
        val cancelled = AtomicBoolean(false)
        startupCancellation.set(cancelled)
        val task = FutureTask { startBlocking(cancelled, refreshInitialSnapshot) }
        val worker = Thread({
            try {
                task.run()
            } finally {
                startupThread.compareAndSet(Thread.currentThread(), null)
                startupCancellation.compareAndSet(cancelled, null)
            }
        }, "Nova-Guest-Tor-Control-Start").apply { isDaemon = true }
        startupThread.set(worker)
        worker.start()
        return try {
            task.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            cancelled.set(true)
            activeEventHandler.set(null)
            task.cancel(true)
            worker.interrupt()
            false
        } catch (_: ExecutionException) {
            false
        } catch (_: InterruptedException) {
            cancelled.set(true)
            activeEventHandler.set(null)
            task.cancel(true)
            worker.interrupt()
            Thread.currentThread().interrupt()
            false
        } finally {
            startupInProgress.set(false)
        }
    }

    private fun startBlocking(cancelled: AtomicBoolean, refreshInitialSnapshot: Boolean): Boolean {
        if (closed.get() || cancelled.get() || started.get()) return false
        val handlerToken = Any()
        return try {
            activeEventHandler.set(handlerToken)
            connection.setEventHandler(object : EventHandler {
                override fun circuitStatus(status: String, circID: String, path: String) {
                    synchronized(stateLock) {
                        if (closed.get() || activeEventHandler.get() !== handlerToken) return@synchronized
                        if (status == "CLOSED" || status == "FAILED") circuits.remove(circID)
                        else circuits[circID] = status
                        refreshTracker.recordCircuit(circID)
                        publishCountsLocked()
                    }
                }
                override fun streamStatus(status: String, streamID: String, target: String) {
                    synchronized(stateLock) {
                        if (closed.get() || activeEventHandler.get() !== handlerToken) return@synchronized
                        if (status == "CLOSED" || status == "FAILED") streams.remove(streamID)
                        else streams[streamID] = status
                        refreshTracker.recordStream(streamID)
                        publishCountsLocked()
                    }
                }
                override fun orConnStatus(status: String, orName: String) {
                    synchronized(stateLock) {
                        if (closed.get() || activeEventHandler.get() !== handlerToken) return@synchronized
                        if (status == "CLOSED" || status == "FAILED") relays.remove(orName)
                        else relays[orName] = status
                        refreshTracker.recordRelay(orName)
                        publishCountsLocked()
                    }
                }
                override fun bandwidthUsed(read: Long, written: Long) = Unit
                override fun newDescriptors(orList: MutableList<String>) = Unit
                override fun message(severity: String, msg: String) = Unit
                override fun unrecognized(type: String, msg: String) = Unit
            })
            // TorService depends on STATUS_CLIENT for its own lifecycle. Preserve it
            // while subscribing to the circuit and stream events Nova needs.
            ensureStartupActive(cancelled)
            connection.setEvents(listOf("STATUS_CLIENT", "CIRC", "STREAM", "ORCONN"))
            ensureStartupActive(cancelled)
            if (!started.compareAndSet(false, true)) throw CancellationException("Tor control startup was superseded.")
            if (refreshInitialSnapshot) refreshNow(cancelled)
            ensureStartupActive(cancelled)
            true
        } catch (_: Exception) {
            activeEventHandler.compareAndSet(handlerToken, null)
            started.set(false)
            false
        }
    }

    fun requestNewCircuit(onComplete: (Result<Unit>) -> Unit = {}): Boolean = submit({
        // NEWNYM requests clean circuits for subsequent streams; it does not
        // promise that existing streams migrate immediately.
        connection.signal("NEWNYM")
    }, onComplete)

    fun requestNewIdentity(onApplied: () -> Unit, onComplete: (Result<Unit>) -> Unit): Boolean = submit({
        connection.signal("NEWNYM")
        if (closed.get()) throw CancellationException("Tor control closed before identity rotation could be applied.")
        onApplied()
    }, onComplete)

    fun refresh(): Boolean = submit({ refreshNow() })

    private inner class ControlCommand(
        private val action: () -> Unit,
        private val onComplete: (Result<Unit>) -> Unit,
    ) : Runnable {
        private val completed = AtomicBoolean(false)

        override fun run() {
            val result = when {
                closed.get() -> Result.failure(IllegalStateException("Tor control is closed."))
                commandChannelFailed.get() -> Result.failure(
                    IllegalStateException("Tor control stopped responding; reconnect Guest Tor before retrying."),
                )
                else -> executeCommandWithTimeout(action)
            }
            complete(result)
        }

        fun cancelBeforeExecution() {
            complete(Result.failure(CancellationException("Tor control closed before the queued command could run.")))
        }

        private fun complete(result: Result<Unit>) {
            val terminal = if (closed.get()) {
                Result.failure(CancellationException("Tor control closed before command completion."))
            } else {
                result
            }
            if (completed.compareAndSet(false, true)) runCatching { onComplete(terminal) }
        }
    }

    private fun submit(action: () -> Unit, onComplete: (Result<Unit>) -> Unit = {}): Boolean {
        if (!started.get() || closed.get() || commandChannelFailed.get()) return false
        return try {
            commands.execute(ControlCommand(action, onComplete))
            true
        } catch (_: RejectedExecutionException) {
            false
        }
    }

    /**
     * Bound user-triggered commands independently from bootstrap. A timeout
     * poisons the line-oriented channel so later commands cannot queue forever.
     */
    private fun executeCommandWithTimeout(action: () -> Unit): Result<Unit> {
        val task = FutureTask<Unit> { action(); Unit }
        val worker = Thread(task, "Nova-Guest-Tor-Control-Command").apply { isDaemon = true }
        commandThread.set(worker)
        worker.start()
        return try {
            task.get(commandTimeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
            Result.success(Unit)
        } catch (error: TimeoutException) {
            commandChannelFailed.set(true)
            task.cancel(true)
            reportConnectionFailure(error)
            Result.failure(TimeoutException("Tor control did not reply within " + commandTimeoutMs + "ms."))
        } catch (error: InterruptedException) {
            commandChannelFailed.set(true)
            task.cancel(true)
            Thread.currentThread().interrupt()
            if (!closed.get()) reportConnectionFailure(error)
            Result.failure(CancellationException("Tor control command was interrupted.").also { it.initCause(error) })
        } catch (error: ExecutionException) {
            commandChannelFailed.set(true)
            val cause = error.cause ?: error
            reportConnectionFailure(cause)
            Result.failure(cause)
        } finally {
            // Retain a still-running handle after timeout so close() can interrupt it
            // again. A TorControlConnection wraps TorService-owned streams and cannot
            // safely be closed by this coordinator.
            if (!worker.isAlive) commandThread.compareAndSet(worker, null)
        }
    }

    @Synchronized
    private fun refreshNow(startup: AtomicBoolean? = null) {
        if (closed.get()) return
        synchronized(stateLock) { refreshTracker.begin() }
        var reconciled = false
        try {
            val bootstrap = readInfo("status/bootstrap-phase", startup).orEmpty()
            val established = readInfo("status/circuit-established", startup) == "1"
            val circuitStatus = readInfo("circuit-status", startup).orEmpty()
            val streamStatus = readInfo("stream-status", startup).orEmpty()
            val relayStatus = readInfo("orconn-status", startup).orEmpty()
            val summary = bootstrap.substringAfter("SUMMARY=", bootstrap.ifBlank { "Tor control connected" })
                .substringBefore('\n').take(120)
            synchronized(stateLock) {
                val touched = refreshTracker.finish()
                reconciled = true
                replaceStates(circuits, circuitStatus, touched.circuits)
                replaceStates(streams, streamStatus, touched.streams)
                replaceStates(relays, relayStatus, touched.relays)
                current.set(
                    GuestTorControlSnapshot(
                        bootstrapSummary = summary,
                        circuitCount = circuits.size,
                        builtCircuits = circuits.values.count { it == "BUILT" },
                        activeStreams = streams.values.count { it in ACTIVE_STREAM_STATES },
                        connectedRelays = relays.values.count { it == "CONNECTED" },
                        circuitEstablished = established,
                    ),
                )
            }
        } finally {
            if (!reconciled) synchronized(stateLock) { refreshTracker.cancel() }
        }
    }

    private fun ensureStartupActive(cancelled: AtomicBoolean) {
        if (closed.get() || cancelled.get() || Thread.currentThread().isInterrupted) {
            throw CancellationException("Tor control startup was cancelled.")
        }
    }

    private fun readInfo(key: String, startup: AtomicBoolean? = null): String? {
        if (closed.get() || startup?.get() == true || Thread.currentThread().isInterrupted) {
            throw CancellationException("Tor control query was cancelled.")
        }
        val result = try {
            connection.getInfo(key)
        } catch (error: Exception) {
            if (closed.get() || startup?.get() == true || Thread.currentThread().isInterrupted) {
                throw CancellationException("Tor control query was cancelled.").also { it.initCause(error) }
            }
            commandChannelFailed.set(true)
            reportConnectionFailure(error)
            throw error
        }
        if (closed.get() || startup?.get() == true || Thread.currentThread().isInterrupted) {
            throw CancellationException("Tor control query was cancelled.")
        }
        return result
    }

    private fun reportConnectionFailure(error: Throwable) {
        if (!closed.get() && connectionFailureReported.compareAndSet(false, true)) {
            runCatching { onConnectionFailure(error) }
        }
    }

    private fun replaceStates(target: ConcurrentHashMap<String, String>, raw: String, newer: Set<String>) {
        replaceGuestTorControlStates(target, raw, newer)
    }

    private fun publishCountsLocked() {
        val previous = current.get()
        current.set(
            previous.copy(
                circuitCount = circuits.size,
                builtCircuits = circuits.values.count { it == "BUILT" },
                activeStreams = streams.values.count { it in ACTIVE_STREAM_STATES },
                connectedRelays = relays.values.count { it == "CONNECTED" },
            ),
        )
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        // Never acquire jtorctl's parser lock during shutdown. A silent peer can hold
        // that lock inside a blocking read; the owning TorService is stopped by the
        // controller immediately after this non-blocking cancellation.
        startupCancellation.getAndSet(null)?.set(true)
        activeEventHandler.set(null)
        startupThread.getAndSet(null)?.interrupt()
        commandThread.getAndSet(null)?.interrupt()
        synchronized(stateLock) { refreshTracker.cancel() }
        // Discard queued actions without executing Tor commands on the closing
        // thread. Their callbacks still receive one terminal cancellation result.
        commands.shutdownNow().forEach { task ->
            (task as? ControlCommand)?.cancelBeforeExecution()
        }
        // TorService owns and closes the underlying control socket when stopped.
        // This coordinator never closes or reconfigures that shared socket.
        circuits.clear()
        streams.clear()
        relays.clear()
    }

    internal companion object {
        private const val START_TIMEOUT_MS = 10_000L
        private const val COMMAND_TIMEOUT_MS = 8_000L
        private val ACTIVE_STREAM_STATES = setOf("NEW", "NEWRESOLVE", "SENTCONNECT", "SENTRESOLVE", "SUCCEEDED", "DETACHED")
    }
}
