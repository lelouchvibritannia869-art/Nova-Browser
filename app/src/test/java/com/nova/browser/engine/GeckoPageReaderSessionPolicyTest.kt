package com.nova.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeckoPageReaderSessionPolicyTest {
    @Test fun permitsOnlyTheSoleRegisteredSession() {
        val requested = Any()
        assertTrue(GeckoPageReaderSessionPolicy.canRead(requested, listOf(requested)))
    }

    @Test fun rejectsWhenAnotherSessionIsOpen() {
        val requested = Any()
        val other = Any()
        assertFalse(GeckoPageReaderSessionPolicy.canRead(requested, listOf(requested, other)))
    }

    @Test fun rejectsARequestFromAnUnregisteredSession() {
        assertFalse(GeckoPageReaderSessionPolicy.canRead(Any(), listOf(Any())))
    }
}
