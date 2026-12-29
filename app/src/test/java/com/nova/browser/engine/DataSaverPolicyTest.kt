package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DataSaverPolicyTest {
    @Test
    fun blocksOnlyLargeOptionalVisualAndMediaRequests() {
        listOf("IMAGE", "MEDIA", "PREFETCH", "image", "imageset", "speculative").forEach {
            assertTrue("$it should be blocked", DataSaverPolicy.shouldBlock(it))
        }
        listOf("MAIN_FRAME", "SCRIPT", "STYLESHEET", "FONT", "XHR", "DOCUMENT").forEach {
            assertFalse("$it must remain available", DataSaverPolicy.shouldBlock(it))
        }
        assertEquals(false, DataSaverPolicy.shouldBlock("unknown"))
    }

    @Test
    fun accumulatorTracksSessionAndCumulativeStatsAndResetsCleanly() {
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
