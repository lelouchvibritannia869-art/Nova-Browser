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

    val snapshot: GuestTorControlSnapshot get() = current.get()

    fun start(): Boolean {
        if (closed.get() || !started.compareAndSet(false, true)) return false
        return try {
            connection.setEventHandler(object : EventHandler {
                override fun circuitStatus(status: String, circID: String, path: String) {
                    circuits[circID] = status
                    publishCounts()
                }
                override fun streamStatus(status: String, streamID: String, target: String) {
                    streams[streamID] = status
                    if (status == "CLOSED" || status == "FAILED") streams.remove(streamID)
                    publishCounts()
                }
                override fun orConnStatus(status: String, orName: String) {
                    relays[orName] = status
                    if (status == "CLOSED" || status == "FAILED") relays.remove(orName)
                    publishCounts()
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

    fun requestNewCircuit(): Boolean = submit {
        // NEWNYM asks Tor to use clean circuits for subsequent streams; it is
        // deliberately a request, not a promise that existing streams migrate.
        connection.signal("NEWNYM")
        refreshNow()
    }

    fun requestNewIdentity(onApplied: () -> Unit): Boolean = submit {
        connection.signal("NEWNYM")
        onApplied()
        refreshNow()
    }

    fun refresh(): Boolean = submit { refreshNow() }

    private fun submit(action: () -> Unit): Boolean {
        if (!started.get() || closed.get()) return false
        return try {
            commands.execute {
                if (!closed.get()) runCatching(action)
            }
            true
        } catch (_: RejectedExecutionException) {
            false
        }
    }

    private fun refreshNow() {
        if (closed.get()) return
        val bootstrap = runCatching { connection.getInfo("status/bootstrap-phase") }.getOrNull().orEmpty()
        val established = runCatching { connection.getInfo("status/circuit-established") }.getOrNull() == "1"
        replaceStates(circuits, runCatching { connection.getInfo("circuit-status") }.getOrNull().orEmpty())
        replaceStates(streams, runCatching { connection.getInfo("stream-status") }.getOrNull().orEmpty())
        replaceStates(relays, runCatching { connection.getInfo("orconn-status") }.getOrNull().orEmpty())
        val summary = bootstrap.substringAfter("SUMMARY=", bootstrap.ifBlank { "Tor control connected" })
            .substringBefore('\n').take(120)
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

    private fun replaceStates(target: ConcurrentHashMap<String, String>, raw: String) {
        target.clear()
        raw.lineSequence().map(String::trim).filter(String::isNotEmpty).forEach { line ->
            val parts = line.split(' ', limit = 3)
            if (parts.size >= 2) target[parts[0]] = parts[1].substringBefore(' ')
        }
    }

    private fun publishCounts() {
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
        commands.shutdownNow()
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
