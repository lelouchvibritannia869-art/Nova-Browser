package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DataSaverPolicyTest {
    @Test fun blocksOnlyLargeOptionalVisualAndMediaRequests() {
        assertTrue(DataSaverPolicy.shouldBlock("IMAGE"))
        assertTrue(DataSaverPolicy.shouldBlock("MEDIA"))
        assertTrue(DataSaverPolicy.shouldBlock("PREFETCH"))
        assertFalse(DataSaverPolicy.shouldBlock("MAIN_FRAME"))
        assertFalse(DataSaverPolicy.shouldBlock("SCRIPT"))
        assertFalse(DataSaverPolicy.shouldBlock("STYLESHEET"))
        assertFalse(DataSaverPolicy.shouldBlock("FONT"))
        assertFalse(DataSaverPolicy.shouldBlock("XHR"))
    }

    @Test fun accumulatorTracksSessionAndCumulativeStatsAndResetsCleanly() {
        val accumulator = DataSaverStatsAccumulator(initialTotalBytes = 1_024L, initialTotalBlocked = 5L)
        val initial = accumulator.snapshot()
        assertEquals(0L, initial.sessionReceivedBytes)
        assertEquals(0L, initial.sessionBlockedRequests)
        assertEquals(1_024L, initial.totalReceivedBytes)
        assertEquals(5L, initial.totalBlockedRequests)

        accumulator.recordReceived(512L)
        accumulator.recordReceived(-100L) // negative values must be clamped to 0
        val afterBlocked = accumulator.recordBlocked()
        assertEquals(512L, afterBlocked.sessionReceivedBytes)
        assertEquals(1L, afterBlocked.sessionBlockedRequests)
        assertEquals(1_536L, afterBlocked.totalReceivedBytes)
        assertEquals(6L, afterBlocked.totalBlockedRequests)

        val reset = accumulator.reset()
        assertEquals(0L, reset.sessionReceivedBytes)
        assertEquals(0L, reset.sessionBlockedRequests)
        assertEquals(0L, reset.totalReceivedBytes)
        assertEquals(0L, reset.totalBlockedRequests)
    }
}
