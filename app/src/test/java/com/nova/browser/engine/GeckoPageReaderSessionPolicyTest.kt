package com.nova.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeckoPageReaderSessionPolicyTest {
    @Test
    fun permitsEachExactRegisteredSessionWhenSeveralSessionsAreOpen() {
        val first = Any()
        val second = Any()
        val registered = listOf(first, second)

        assertTrue(GeckoPageReaderSessionPolicy.canRead(first, registered))
        assertTrue(GeckoPageReaderSessionPolicy.canRead(second, registered))
        assertFalse(GeckoPageReaderSessionPolicy.canRead(Any(), registered))
    }

    @Test
    fun bindsEachNativePortOnlyToItsRegisteredSession() {
        val first = Any()
        val second = Any()
        val registered = listOf(first, second)

        assertTrue(GeckoPageReaderSessionPolicy.canBindPort(first, registered))
        assertTrue(GeckoPageReaderSessionPolicy.canBindPort(second, registered))
    }

    @Test
    fun permitsReadingAnExactRegisteredSession() {
        val session = Any()
        assertTrue(GeckoPageReaderSessionPolicy.canRead(session, listOf(session)))
        assertFalse(GeckoPageReaderSessionPolicy.canRead(session, emptyList()))
    }

    @Test
    fun rejectsAnUnregisteredSession() {
        val registered = listOf(Any())
        assertFalse(GeckoPageReaderSessionPolicy.canRead(Any(), registered))
        assertFalse(GeckoPageReaderSessionPolicy.canBindPort(Any(), registered))
    }

    @Test
    fun rejectsANullPortSenderSession() {
        assertFalse(GeckoPageReaderSessionPolicy.canBindPort(null, listOf(Any())))
    }

    @Test
    fun usesIdentityRatherThanValueEquality() {
        val registered = Any()
        val equalButDifferent = object {
            override fun equals(other: Any?) = true
            override fun hashCode() = 1
        }
        assertFalse(GeckoPageReaderSessionPolicy.canRead(equalButDifferent, listOf(registered)))
    }
}
