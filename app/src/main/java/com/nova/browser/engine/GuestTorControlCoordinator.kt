package com.nova.browser.engine

import net.freehaven.tor.control.EventHandler
import net.freehaven.tor.control.TorControlConnection
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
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

/**
 * Uses the authenticated control connection owned by Guardian Project TorService.
 * It never creates a second Tor daemon or exposes the control socket outside the app.
 */
internal class GuestTorControlCoordinator(
    private val connection: TorControlConnection,
) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val started = AtomicBoolean(false)
    private val commands = Executors.newSingleThreadExecutor { task ->
        Thread(task, "Nova-Guest-Tor-Control").apply { isDaemon = true }
    }
    private val circuits = ConcurrentHashMap<String, String>()
    private val streams = ConcurrentHashMap<String, String>()
    private val relays = ConcurrentHashMap<String, String>()
    private val current = AtomicReference(GuestTorControlSnapshot())
    private val stateLock = Any()
    // IDs changed by events while a baseline query is in flight.
    private val touchedCircuits = HashSet<String>()
    private val touchedStreams = HashSet<String>()
    private val touchedRelays = HashSet<String>()

    val snapshot: GuestTorControlSnapshot get() = current.get()

    fun start(): Boolean {
        if (closed.get() || !started.compareAndSet(false, true)) return false
        return try {
            connection.setEventHandler(object : EventHandler {
                override fun circuitStatus(status: String, circID: String, path: String) {
                    synchronized(stateLock) {
                        if (status == "CLOSED" || status == "FAILED") circuits.remove(circID)
                        else circuits[circID] = status
                        touchedCircuits.add(circID)
                        publishCountsLocked()
                    }
                }
                override fun streamStatus(status: String, streamID: String, target: String) {
                    synchronized(stateLock) {
                        if (status == "CLOSED" || status == "FAILED") streams.remove(streamID)
                        else streams[streamID] = status
                        touchedStreams.add(streamID)
                        publishCountsLocked()
                    }
                }
                override fun orConnStatus(status: String, orName: String) {
                    synchronized(stateLock) {
                        if (status == "CLOSED" || status == "FAILED") relays.remove(orName)
                        else relays[orName] = status
                        touchedRelays.add(orName)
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
            connection.setEvents(listOf("STATUS_CLIENT", "CIRC", "STREAM", "ORCONN"))
            refreshNow()
            true
        } catch (_: Exception) {
            runCatching { connection.setEventHandler(null) }
            started.set(false)
            false
        }
    }

    fun requestNewCircuit(onComplete: (Result<Unit>) -> Unit = {}): Boolean = submit({
        // NEWNYM requests clean circuits for subsequent streams; it does not
        // promise that existing streams migrate immediately.
        connection.signal("NEWNYM")
        refreshNow()
    }, onComplete)

    fun requestNewIdentity(onApplied: () -> Unit, onComplete: (Result<Unit>) -> Unit): Boolean = submit({
        connection.signal("NEWNYM")
        onApplied()
        refreshNow()
    }, onComplete)

    fun refresh(): Boolean = submit({ refreshNow() })

    private fun submit(action: () -> Unit, onComplete: (Result<Unit>) -> Unit = {}): Boolean {
        if (!started.get() || closed.get()) return false
        return try {
            commands.execute {
                val result = if (closed.get()) Result.failure(IllegalStateException("Tor control is closed."))
                    else runCatching(action)
                runCatching { onComplete(result) }
            }
            true
        } catch (_: RejectedExecutionException) {
            false
        }
    }

    @Synchronized
    private fun refreshNow() {
        if (closed.get()) return
        synchronized(stateLock) {
            touchedCircuits.clear()
            touchedStreams.clear()
            touchedRelays.clear()
        }
        val bootstrap = runCatching { connection.getInfo("status/bootstrap-phase") }.getOrNull().orEmpty()
        val established = runCatching { connection.getInfo("status/circuit-established") }.getOrNull() == "1"
        val circuitStatus = runCatching { connection.getInfo("circuit-status") }.getOrNull().orEmpty()
        val streamStatus = runCatching { connection.getInfo("stream-status") }.getOrNull().orEmpty()
        val relayStatus = runCatching { connection.getInfo("orconn-status") }.getOrNull().orEmpty()
        val summary = bootstrap.substringAfter("SUMMARY=", bootstrap.ifBlank { "Tor control connected" })
            .substringBefore('\n').take(120)
        synchronized(stateLock) {
            replaceStates(circuits, circuitStatus, touchedCircuits)
            replaceStates(streams, streamStatus, touchedStreams)
            replaceStates(relays, relayStatus, touchedRelays)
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
    }

    private fun replaceStates(target: ConcurrentHashMap<String, String>, raw: String, newer: Set<String>) {
        // Entries changed by newer events win over the queried baseline.
        target.keys.retainAll(newer)
        raw.lineSequence().map(String::trim).filter(String::isNotEmpty).forEach { line ->
            val parts = line.split(' ', limit = 3)
            if (parts.size >= 2 && parts[0] !in newer) {
                val status = parts[1].substringBefore(' ')
                if (status == "CLOSED" || status == "FAILED") target.remove(parts[0])
                else target[parts[0]] = status
            }
        }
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
        // shutdown(), not shutdownNow(): queued requests still run and report failure.
        commands.shutdown()
        // TorService owns the connection. Restore its required event subscription
        // and detach only Nova's handler; never close or shut down Tor itself here.
        runCatching { connection.setEvents(listOf("STATUS_CLIENT")) }
        runCatching { connection.setEventHandler(null) }
        circuits.clear()
        streams.clear()
        relays.clear()
    }

    internal companion object {
        private val ACTIVE_STREAM_STATES = setOf("NEW", "NEWRESOLVE", "SENTCONNECT", "SENTRESOLVE", "SUCCEEDED", "DETACHED")
    }
}
