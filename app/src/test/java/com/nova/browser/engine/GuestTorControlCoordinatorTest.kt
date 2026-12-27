package com.nova.browser.engine

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.PipedOutputStream
import java.io.PipedInputStream
import java.util.concurrent.LinkedBlockingQueue
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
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
    @Test
    fun controlChannelFailureAfterReadinessDoesNotRequireStoppingTheTorDataPlane() {
        assertFalse(shouldStopGuestTorAfterControlFailure(isReady = true))
        assertTrue(shouldStopGuestTorAfterControlFailure(isReady = false))
    }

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
        val control = StartupThenSilentControl()
        val coordinator = GuestTorControlCoordinator(
            TorControlConnection(control.input, control.output),
            commandTimeoutMs = 200,
        )
        try {
            assertTrue("Control startup should complete from supplied baseline replies.", coordinator.start(timeoutMs = 1_500))
            control.becomeSilent()
            val completed = CountDownLatch(1)
            val result = AtomicReference<Result<Unit>?>()
            assertTrue(coordinator.requestNewCircuit {
                result.set(it)
                completed.countDown()
            })
            assertTrue("New Circuit did not report the silent control channel.", completed.await(1, TimeUnit.SECONDS))
            assertTrue("A silent Tor control channel must report failure.", result.get()?.isFailure == true)
            assertFalse("A poisoned control channel must not expose a stale status snapshot.", coordinator.isAvailable)
            val workerExitDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1)
            while (System.nanoTime() < workerExitDeadline &&
                Thread.getAllStackTraces().keys.any { it.name == "Nova-Guest-Tor-Control-Command" && it.isAlive }
            ) {
                Thread.sleep(10)
            }
            assertFalse(
                "Timed-out command worker must exit after its interruptible response wait is cancelled.",
                Thread.getAllStackTraces().keys.any { it.name == "Nova-Guest-Tor-Control-Command" && it.isAlive },
            )
            assertFalse("Timed-out control channel must reject later work.", coordinator.requestNewCircuit())
        } finally {
            coordinator.close()
            control.close()
        }
    }

    @Test(timeout = 5_000)
    fun repeatedStartIsIdempotentAndDoesNotRepeatControlQueries() {
        val control = StartupThenSilentControl()
        val coordinator = GuestTorControlCoordinator(TorControlConnection(control.input, control.output))
        try {
            assertTrue(coordinator.start(timeoutMs = 1_500, refreshInitialSnapshot = false))
            val before = String(control.outputBytes(), StandardCharsets.UTF_8)
            assertTrue(coordinator.start(timeoutMs = 1_500, refreshInitialSnapshot = false))
            val after = String(control.outputBytes(), StandardCharsets.UTF_8)
            assertEquals(before, after)
            assertFalse("Startup must not block on aggregate status queries when refresh is deferred.", after.contains("GETINFO"))
        } finally {
            coordinator.close()
            control.close()
        }
    }

    @Test(timeout = 5_000)
    fun successfulNewCircuitReportsTorControlSuccess() {
        val control = StartupThenSilentControl()
        val coordinator = GuestTorControlCoordinator(TorControlConnection(control.input, control.output))
        try {
            assertTrue(coordinator.start(timeoutMs = 1_500))
            val completed = CountDownLatch(1)
            val result = AtomicReference<Result<Unit>?>()
            assertTrue(coordinator.requestNewCircuit {
                result.set(it)
                completed.countDown()
            })
            assertTrue("New Circuit did not complete", completed.await(1, TimeUnit.SECONDS))
            assertTrue(
                "New Circuit should report the Tor control success reply: ${result.get()?.exceptionOrNull()}",
                result.get()?.isSuccess == true,
            )
        } finally {
            coordinator.close()
            control.close()
        }
    }

    @Test(timeout = 5_000)
    fun successfulNewIdentityReportsTorControlSuccessAndAppliesRotation() {
        val control = StartupThenSilentControl()
        val coordinator = GuestTorControlCoordinator(TorControlConnection(control.input, control.output))
        try {
            assertTrue(coordinator.start(timeoutMs = 1_500))
            val applied = java.util.concurrent.atomic.AtomicBoolean(false)
            val completed = CountDownLatch(1)
            val result = AtomicReference<Result<Unit>?>()
            assertTrue(coordinator.requestNewIdentity(
                onApplied = { applied.set(true) },
                onComplete = {
                    result.set(it)
                    completed.countDown()
                },
            ))
            assertTrue("New Identity did not complete", completed.await(1, TimeUnit.SECONDS))
            assertTrue("New Identity should report the Tor control success reply", result.get()?.isSuccess == true)
            assertTrue("Identity rotation must run only after NEWNYM succeeds", applied.get())
        } finally {
            coordinator.close()
            control.close()
        }
    }

    @Test(timeout = 5_000)
    fun closeCompletesQueuedCommandsWithoutExecutingTorActionsOnTheClosingThread() {
        val control = StartupThenSilentControl()
        val coordinator = GuestTorControlCoordinator(
            TorControlConnection(control.input, control.output),
            commandTimeoutMs = 5_000,
        )
        try {
            assertTrue(coordinator.start(timeoutMs = 1_500))
            control.becomeSilent()

            val firstCompleted = CountDownLatch(1)
            val firstResult = AtomicReference<Result<Unit>?>()
            assertTrue(coordinator.requestNewCircuit {
                firstResult.set(it)
                firstCompleted.countDown()
            })
            assertTrue("First NEWNYM command never reached the fake control connection", control.newnymSeen.await(1, TimeUnit.SECONDS))

            val applied = java.util.concurrent.atomic.AtomicBoolean(false)
            val queuedCompleted = CountDownLatch(1)
            val queuedResult = AtomicReference<Result<Unit>?>()
            assertTrue(coordinator.requestNewIdentity(
                onApplied = { applied.set(true) },
                onComplete = {
                    queuedResult.set(it)
                    queuedCompleted.countDown()
                },
            ))

            coordinator.close()

            assertTrue("Running command did not receive a terminal result", firstCompleted.await(1, TimeUnit.SECONDS))
            assertTrue(firstResult.get()?.isFailure == true)
            assertTrue("Queued command callback was lost during shutdown", queuedCompleted.await(1, TimeUnit.SECONDS))
            assertTrue(queuedResult.get()?.isFailure == true)
            assertFalse("Queued Tor action must not run after coordinator close", applied.get())
        } finally {
            coordinator.close()
            control.close()
        }
    }

    @Test(timeout = 5_000)
    fun concurrentShutdownIsIdempotentAndDoesNotWaitForSilentControlReads() {
        val input = ReplyThenInterruptInputStream()
        val coordinator = GuestTorControlCoordinator(TorControlConnection(input, ByteArrayOutputStream()))
        val starter = Thread { coordinator.start(timeoutMs = 4_000) }
        starter.start()
        assertTrue("Startup did not reach the simulated silent control read.", input.blocked.await(1, TimeUnit.SECONDS))

        val closers = (1..4).map {
            Thread { coordinator.close() }.apply { start() }
        }
        closers.forEach { it.join(500) }
        assertFalse("Concurrent close must return within its bounded deadline.", closers.any { it.isAlive })
        starter.join(1_000)
        assertFalse("Cancelled startup worker did not exit after its interruptible read was released.", starter.isAlive)
    }

    @Test(timeout = 5_000)
    fun unexpectedControlConnectionFailurePoisonsChannelAndNotifiesOnce() {
        val control = StartupThenSilentControl()
        val failureCount = AtomicInteger()
        val failureNotified = CountDownLatch(1)
        val coordinator = GuestTorControlCoordinator(
            TorControlConnection(control.input, control.output),
            onConnectionFailure = {
                failureCount.incrementAndGet()
                failureNotified.countDown()
            },
        )
        try {
            assertTrue(coordinator.start(timeoutMs = 1_500))
            control.close()
            val completed = CountDownLatch(1)
            val result = AtomicReference<Result<Unit>?>()
            assertTrue(coordinator.requestNewCircuit {
                result.set(it)
                completed.countDown()
            })
            assertTrue("Broken control connection did not complete the command.", completed.await(1, TimeUnit.SECONDS))
            assertTrue(result.get()?.isFailure == true)
            assertTrue("Unexpected control failure was not reported to the owner.", failureNotified.await(1, TimeUnit.SECONDS))
            assertEquals(1, failureCount.get())
            assertFalse("A failed control channel must reject subsequent operations.", coordinator.requestNewCircuit())
        } finally {
            coordinator.close()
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
        // jtorctl starts its reader before registering the waiter, and drops a reply that arrives
        // in between. Release the fake reply only after the first command has been flushed.
        val output = object : ByteArrayOutputStream() {
            override fun flush() = input.commandSent.countDown()
        }
        val coordinator = GuestTorControlCoordinator(TorControlConnection(input, output))

        assertFalse(coordinator.start(timeoutMs = 2_000))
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
    fun baselineRefreshPreservesLiveEntriesAndOnlyRemovesTrulyStaleIds() {
        val states = ConcurrentHashMap<String, String>()
        states["existing"] = "LAUNCHED"
        states["stale"] = "BUILT"
        states["event-updated"] = "EXTENDED"

        replaceGuestTorControlStates(
            states,
            """existing BUILT
new-circuit BUILT
event-updated BUILT""",
            setOf("event-updated"),
        )

        assertEquals("BUILT", states["existing"])
        assertEquals("BUILT", states["new-circuit"])
        assertEquals("EXTENDED", states["event-updated"])
        assertFalse(states.containsKey("stale"))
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
    val commandSent = CountDownLatch(1)

    override fun read(): Int {
        if (offset >= reply.size) return blockUntilInterrupted()
        commandSent.await()
        return reply[offset++].toInt() and 0xff
    }

    override fun read(buffer: ByteArray, start: Int, length: Int): Int = when {
        length == 0 -> 0
        offset >= reply.size -> blockUntilInterrupted()
        else -> {
            commandSent.await()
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

private class StartupThenSilentControl : java.io.Closeable {
    // Not a PipedInputStream: that fails with "Pipe broken" once the last writing thread exits,
    // and each coordinator command writes from its own short-lived thread.
    private val replies = QueueInputStream()
    val input: InputStream = replies

    @Volatile
    private var silent = false

    private val allCommands = ByteArrayOutputStream()
    fun outputBytes(): ByteArray = synchronized(allCommands) { allCommands.toByteArray() }
    val newnymSeen = CountDownLatch(1)

    val output = object : OutputStream() {
        private val command = ByteArrayOutputStream()

        override fun write(value: Int) {
            if (value == '\n'.code) {
                val line = String(command.toByteArray(), StandardCharsets.US_ASCII).trim()
                command.reset()
                synchronized(allCommands) { allCommands.write((line + "\\n").toByteArray(StandardCharsets.US_ASCII)) }
                if (line.startsWith("SIGNAL NEWNYM")) newnymSeen.countDown()
                if (!silent) respond(line)
            } else {
                command.write(value)
            }
        }

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            for (index in offset until offset + length) write(buffer[index].toInt() and 0xff)
        }

        private fun respond(command: String) {
            val response = when {
                command.startsWith("GETINFO status/bootstrap-phase") ->
                    "250-status/bootstrap-phase=NOTICE BOOTSTRAP PROGRESS=100 SUMMARY=Done\r\n250 OK\r\n"
                command.startsWith("GETINFO status/circuit-established") ->
                    "250-status/circuit-established=1\r\n250 OK\r\n"
                command.startsWith("GETINFO circuit-status") ->
                    "250+circuit-status=\r\n.\r\n250 OK\r\n"
                command.startsWith("GETINFO stream-status") ->
                    "250+stream-status=\r\n.\r\n250 OK\r\n"
                command.startsWith("GETINFO orconn-status") ->
                    "250+orconn-status=\r\n.\r\n250 OK\r\n"
                else -> "250 OK\r\n"
            }
            replies.send(response.toByteArray(StandardCharsets.US_ASCII))
        }
    }

    fun becomeSilent() {
        silent = true
    }

    override fun close() {
        replies.close()
    }
}

private class QueueInputStream : InputStream() {
    private val bytes = LinkedBlockingQueue<Int>()

    fun send(data: ByteArray) = data.forEach { bytes.put(it.toInt() and 0xff) }

    override fun read(): Int {
        val next = bytes.take()
        if (next == END) bytes.put(END)
        return next
    }

    override fun read(buffer: ByteArray, start: Int, length: Int): Int {
        if (length == 0) return 0
        val first = read()
        if (first == END) return END
        buffer[start] = first.toByte()
        var count = 1
        while (count < length) {
            val next = bytes.peek()
            if (next == null || next == END) break
            buffer[start + count] = bytes.take().toByte()
            count++
        }
        return count
    }

    override fun close() = bytes.put(END)

    private companion object {
        const val END = -1
    }
}
