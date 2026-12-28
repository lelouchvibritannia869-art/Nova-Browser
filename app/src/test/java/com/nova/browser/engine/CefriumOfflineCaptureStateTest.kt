package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CefriumOfflineCaptureStateTest {
    @Test fun ownerRegistryStopsAtItsBoundAndFailsCaptureClosed() {
        val state = CefriumOfflineCaptureState("https://page.example", "Page")
        repeat(CefriumOfflineCaptureState.MAX_RESOURCE_OWNERS) { index ->
            assertTrue(state.registerOwner("https://cdn.example/$index.js", "https://page.example"))
        }
        assertFalse(state.registerOwner("https://cdn.example/overflow.js", "https://page.example"))
        assertTrue(state.overflow)
        assertEquals(CefriumOfflineCaptureState.MAX_RESOURCE_OWNERS, state.owners.size)
    }

    @Test fun reRegisteringAnExistingUrlDoesNotConsumeAnotherSlot() {
        val state = CefriumOfflineCaptureState("https://page.example", "Page")
        assertTrue(state.registerOwner("https://cdn.example/app.js#first", "https://page.example"))
        assertTrue(state.registerOwner("https://cdn.example/app.js#second", "https://page.example/redirected"))
        assertEquals(1, state.owners.size)
        assertEquals("https://page.example/redirected", state.owners["https://cdn.example/app.js"])
    }

    @Test fun capturePayloadStopsAtTheByteBudgetAndClearsBufferedData() {
        val state = CefriumOfflineCaptureState("https://page.example", "Page")
        assertTrue(state.reserveBytes(CefriumOfflineCaptureState.MAX_CAPTURE_BYTES - 1L))
        assertEquals(CefriumOfflineCaptureState.MAX_CAPTURE_BYTES - 1L, state.bufferedBytes.get())

        assertFalse(state.reserveBytes(2L))
        assertTrue(state.overflow)
        assertEquals(0L, state.bufferedBytes.get())
        assertTrue(state.buffers.isEmpty())
        assertTrue(state.resources.isEmpty())
    }
}
