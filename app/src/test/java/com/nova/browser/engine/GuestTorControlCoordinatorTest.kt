package com.nova.browser.engine

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import net.freehaven.tor.control.TorControlConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestTorControlCoordinatorTest {
    @Test(timeout = 5_000) fun silentTorCannotHangStartupOrShutdown() {
        val replies = PipedOutputStream()
        val connection = TorControlConnection(PipedInputStream(replies), ByteArrayOutputStream())
        val coordinator = GuestTorControlCoordinator(connection)

        assertFalse(coordinator.start(timeoutMs = 300))
        coordinator.close()
        replies.close()
    }

    @Test(timeout = 5_000)
    fun silentTorAfterStartupCompletesNewCircuitWithFailureInsteadOfHanging() {
        val input = StartupThenSilentInputStream()
        val output = ByteArrayOutputStream()
        val coordinator = GuestTorControlCoordinator(
            TorControlConnection(input, output),
            commandTimeoutMs = 200,
        )
        try {
            assertTrue("Control startup should complete from supplied baseline replies.", coordinator.start(timeoutMs = 1_500))
            val completed = CountDownLatch(1)
            val result = AtomicReference<Result<Unit>?>()
            assertTrue(coordinator.requestNewCircuit {
                result.set(it)
                completed.countDown()
            })
            assertTrue("New Circuit did not report the silent control channel.", completed.await(1, TimeUnit.SECONDS))
            assertTrue("A silent Tor control channel must report failure.", result.get()?.isFailure == true)
            assertFalse("Timed-out control channel must reject later work.", coordinator.requestNewCircuit())
        } finally {
            coordinator.close()
            input.release()
        }
    }

    @Test fun torControlSnapshotsArePrivacyMinimalAndDoNotExposeTargets() {
        val snapshot = GuestTorControlSnapshot(
            bootstrapSummary = "Done", circuitCount = 3, builtCircuits = 2,
            activeStreams = 4, connectedRelays = 5, circuitEstablished = true,
        )
        assertEquals("Done", snapshot.bootstrapSummary)
        assertEquals(3, snapshot.circuitCount)
        assertEquals(2, snapshot.builtCircuits)
        assertEquals(4, snapshot.activeStreams)
        assertEquals(5, snapshot.connectedRelays)
        assertEquals(true, snapshot.circuitEstablished)
    }

    @Test(timeout = 5_000)
    fun startupTimeoutDoesNotContinueIssuingStatusQueriesAfterInterruptedRead() {
        val input = ReplyThenInterruptInputStream()
        val output = ByteArrayOutputStream()
        val coordinator = GuestTorControlCoordinator(TorControlConnection(input, output))

        assertFalse(coordinator.start(timeoutMs = 250))
        assertTrue("Tor control read never started", input.blocked.await(1, TimeUnit.SECONDS))
        Thread.sleep(100)
        val commands = String(output.toByteArray(), StandardCharsets.UTF_8)
        assertEquals(
            "Startup continued issuing GETINFO after cancellation: $commands",
            1,
            Regex("GETINFO ").findAll(commands).count(),
        )
        coordinator.close()
    }


    @Test
    fun refreshTrackerRetainsOnlyEventsDuringAnActiveBaselineRefresh() {
        val tracker = GuestTorControlRefreshTracker()
        tracker.recordCircuit("outside-refresh")
        tracker.begin()
        tracker.recordCircuit("circ-1")
        tracker.recordStream("stream-1")
        tracker.recordRelay("relay-1")
        val first = tracker.finish()
        assertEquals(setOf("circ-1"), first.circuits)
        assertEquals(setOf("stream-1"), first.streams)
        assertEquals(setOf("relay-1"), first.relays)

        tracker.recordCircuit("outside-second-refresh")
        tracker.begin()
        tracker.recordCircuit("circ-2")
        val second = tracker.finish()
        assertEquals(setOf("circ-2"), second.circuits)
        assertEquals(emptySet<String>(), second.streams)
        assertEquals(emptySet<String>(), second.relays)
    }
}

private class ReplyThenInterruptInputStream : InputStream() {
    private val reply = "250 OK\r\n".toByteArray(StandardCharsets.US_ASCII)
    private var offset = 0
    val blocked = CountDownLatch(1)
    val blockedReads = AtomicInteger()

    override fun read(): Int =
        if (offset < reply.size) reply[offset++].toInt() and 0xff else blockUntilInterrupted()

    override fun read(buffer: ByteArray, start: Int, length: Int): Int = when {
        length == 0 -> 0
        offset >= reply.size -> blockUntilInterrupted()
        else -> {
            val count = minOf(length, reply.size - offset)
            System.arraycopy(reply, offset, buffer, start, count)
            offset += count
            count
        }
    }

    private fun blockUntilInterrupted(): Int {
        blockedReads.incrementAndGet()
        blocked.countDown()
        try {
            CountDownLatch(1).await()
        } catch (error: InterruptedException) {
            Thread.interrupted()
            throw IOException("Simulated control socket interruption", error)
        }
        return -1
    }

}

private class StartupThenSilentInputStream : InputStream() {
    // SETEVENTS and the five baseline GETINFO queries can consume more than
    // one status line each in jtorctl. Keep enough valid replies for startup,
    // then deliberately become silent for the user-triggered command.
    private val startupReplies = ("250 OK\r\n".repeat(32)).toByteArray(StandardCharsets.US_ASCII)
    private var offset = 0
    private val releaseSilence = CountDownLatch(1)

    override fun read(): Int {
        if (offset < startupReplies.size) return startupReplies[offset++].toInt() and 0xff
        while (releaseSilence.count > 0) {
            try { releaseSilence.await() } catch (_: InterruptedException) { /* emulate silent socket */ }
        }
        return -1
    }

    override fun read(buffer: ByteArray, start: Int, length: Int): Int {
        if (length == 0) return 0
        if (offset < startupReplies.size) {
            val count = minOf(length, startupReplies.size - offset)
            System.arraycopy(startupReplies, offset, buffer, start, count)
            offset += count
            return count
        }
        return read().let { if (it < 0) -1 else { buffer[start] = it.toByte(); 1 } }
    }

    fun release() { releaseSilence.countDown() }
}
