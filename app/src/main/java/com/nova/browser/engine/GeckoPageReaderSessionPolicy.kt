package com.nova.browser.engine

/** Identity-based guard used by the GeckoView 149 page-reader bridge. */
internal object GeckoPageReaderSessionPolicy {
    fun canRead(requestedSession: Any, registeredSessions: Collection<Any>): Boolean =
        registeredSessions.size == 1 && registeredSessions.firstOrNull() === requestedSession
}
