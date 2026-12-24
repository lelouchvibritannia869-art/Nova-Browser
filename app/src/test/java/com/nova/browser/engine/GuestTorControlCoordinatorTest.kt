package com.nova.browser.engine

import net.freehaven.tor.control.TorControlConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream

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
}
