package com.nova.browser.engine

/** Synchronous Guest Tor request gate backed by the native policy core on Android. */
internal object GuestTorRequestGate {
    fun shouldBlock(guest: Boolean, torReady: Boolean, torBound: Boolean, socksPort: Int, torLost: Boolean): Boolean =
        NovaCore.guestTorShouldBlock(guest, torReady, torBound, socksPort, torLost)
}
