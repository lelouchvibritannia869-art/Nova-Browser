package com.nova.browser.engine

import net.freehaven.tor.control.TorControlConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.io.InputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class GuestTorControlCoordinatorTest {
    @Test(timeout = 5_000) fun silentTorCannotHangStartupOrShutdown() {
        val replies = PipedOutputStream()
        val connection = TorControlConnection(PipedInputStream(replies), ByteArrayOutputStream())
        val coordinator = GuestTorControlCoordinator(connection)

        assertFalse(coordinator.start(timeoutMs = 300))
        coordinator.close()
        replies.close()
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
        assertEquals("Startup continued issuing GETINFO after cancellation: $commands", 1, Regex("GETINFO ").findAll(commands).count())
        coordinator.close()
    }

}


private class ReplyThenInterruptInputStream : InputStream() {
    private val reply = "250 OK\r\n".toByteArray(StandardCharsets.US_ASCII)
    private var offset = 0
    val blocked = CountDownLatch(1)
    val blockedReads = AtomicInteger()

    override fun read(): Int {
        if (offset < reply.size) return reply[offset++].toInt() and 0xff
        return blockUntilInterrupted()
    }

    override fun read(buffer: ByteArray, start: Int, length: Int): Int {
        if (length == 0) return 0
        if (offset < reply.size) {
            val count = minOf(length, reply.size - offset)
            System.arraycopy(reply, offset, buffer, start, count)
            offset += count
            return count
        }
        return blockUntilInterrupted()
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
