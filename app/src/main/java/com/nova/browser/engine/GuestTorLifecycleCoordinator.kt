package com.nova.browser.engine

/** Proof emitted only after GuestTorServiceController verifies a Tor exit through the SOCKS route. */
internal class VerifiedGuestTorExit internal constructor(val socksPort: Int) {
    init {
        require(socksPort in 1..65_535) { "A verified Tor exit must have a valid SOCKS port" }
    }
}

/** Small fail-closed state boundary shared by Guest Tor loss and verified recovery handling. */
internal class GuestTorLifecycleCoordinator {
    private val state = GuestTorIsolationState()
    val torLost: Boolean get() = state.torLost
    fun beginLoss(closing: Boolean): Boolean = state.beginLoss(closing)
    fun resetAfterVerifiedRecovery(verifiedExit: VerifiedGuestTorExit): Boolean =
        state.resetAfterVerifiedRecovery(verifiedExit)
}
