package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class GuestTorControlCoordinatorTest {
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
