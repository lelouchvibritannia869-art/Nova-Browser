package com.nova.browser.engine

/** Identity-based guards used by the GeckoView page-reader bridge. */
internal object GeckoPageReaderSessionPolicy {
    fun canRead(requestedSession: Any, registeredSessions: Collection<Any>): Boolean =
        registeredSessions.any { it === requestedSession }

    fun canBindPort(senderSession: Any?, registeredSessions: Collection<Any>): Boolean =
        senderSession != null && registeredSessions.any { it === senderSession }
}
