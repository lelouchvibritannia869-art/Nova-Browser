package com.nova.browser.engine

/**
 * Synchronous request gate for Guest Tor. The Gecko UI being disabled is not a
 * security boundary: every navigation must also observe a live, bound and
 * verified Tor service with a valid SOCKS endpoint.
 */
internal object GuestTorRequestGate {
    fun shouldBlock(
        guest: Boolean,
        torReady: Boolean,
        torBound: Boolean,
        socksPort: Int,
        torLost: Boolean
    ): Boolean {
        if (!guest) return false
        return torLost || !torReady || !torBound || socksPort !in 1..65_535
    }
}
