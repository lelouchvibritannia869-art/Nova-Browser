package com.nova.browser.engine

import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CefriumLoadStartGenerationPolicyTest {
    @Test
    fun unreservedSameUrlReloadAndHistoryRevisitAdvanceGeneration() {
        val counter = AtomicLong(8L)

        val reload = CefriumLoadStartGenerationPolicy.resolve(
            PendingNavigationStart.Missing, counter, hasSeenDocumentUrl = true
        )
        val history = CefriumLoadStartGenerationPolicy.resolve(
            PendingNavigationStart.Missing, counter, hasSeenDocumentUrl = true
        )

        assertEquals(9L, reload?.generation)
        assertTrue(reload?.markPageUrlAmbiguous == true)
        assertEquals(10L, history?.generation)
        assertTrue(history?.markPageUrlAmbiguous == true)
        assertEquals(10L, counter.get())
    }

    @Test
    fun newUnreservedDocumentAdvancesWithoutMarkingUrlAmbiguous() {
        val counter = AtomicLong(3L)

        val decision = CefriumLoadStartGenerationPolicy.resolve(
            PendingNavigationStart.Missing, counter, hasSeenDocumentUrl = false
        )

        assertEquals(4L, decision?.generation)
        assertFalse(decision?.markPageUrlAmbiguous == true)
        assertEquals(4L, counter.get())
    }

    @Test
    fun matchedReservationKeepsItsGenerationAndDoesNotAdvanceCounter() {
        val counter = AtomicLong(12L)

        val decision = CefriumLoadStartGenerationPolicy.resolve(
            PendingNavigationStart.Matched(11L), counter, hasSeenDocumentUrl = true
        )

        assertEquals(11L, decision?.generation)
        assertFalse(decision?.markPageUrlAmbiguous == true)
        assertEquals(12L, counter.get())
    }

    @Test
    fun staleStartIsIgnoredWithoutChangingGeneration() {
        val counter = AtomicLong(12L)

        val decision = CefriumLoadStartGenerationPolicy.resolve(
            PendingNavigationStart.Stale, counter, hasSeenDocumentUrl = true
        )

        assertNull(decision)
        assertEquals(12L, counter.get())
    }
}
