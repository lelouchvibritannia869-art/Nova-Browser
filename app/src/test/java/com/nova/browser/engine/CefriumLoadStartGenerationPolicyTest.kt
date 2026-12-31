package com.nova.browser.engine

import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CefriumLoadStartGenerationPolicyTest {
    @Test
    fun matchedReservationKeepsItsGeneration() {
        val counter = AtomicLong(10)

        val result = CefriumLoadStartGenerationPolicy.resolve(
            PendingNavigationStart.Matched(7), counter, hasSeenDocumentUrl = true
        )

        assertEquals(CefriumLoadStartGenerationDecision(7, false), result)
        assertEquals(10L, counter.get())
    }

    @Test
    fun staleCallbackIsIgnoredWithoutAdvancingGeneration() {
        val counter = AtomicLong(10)

        val result = CefriumLoadStartGenerationPolicy.resolve(
            PendingNavigationStart.Stale, counter, hasSeenDocumentUrl = false
        )

        assertNull(result)
        assertEquals(10L, counter.get())
    }

    @Test
    fun missingReservationAdvancesGenerationForNewDocument() {
        val counter = AtomicLong(10)

        val result = CefriumLoadStartGenerationPolicy.resolve(
            PendingNavigationStart.Missing, counter, hasSeenDocumentUrl = false
        )

        assertEquals(CefriumLoadStartGenerationDecision(11, false), result)
        assertEquals(11L, counter.get())
    }

    @Test
    fun missingReservationMarksPreviouslySeenDocumentUrlAmbiguous() {
        val counter = AtomicLong(10)

        val result = CefriumLoadStartGenerationPolicy.resolve(
            PendingNavigationStart.Missing, counter, hasSeenDocumentUrl = true
        )

        assertEquals(CefriumLoadStartGenerationDecision(11, true), result)
        assertEquals(11L, counter.get())
    }
}
