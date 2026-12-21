package com.nova.browser.engine

/** Small fail-closed state boundary shared by Guest Tor loss and verified recovery handling. */
internal class GuestTorLifecycleCoordinator {
    private val state = GuestTorIsolationState()
    val torLost: Boolean get() = state.torLost
    fun beginLoss(closing: Boolean): Boolean = state.beginLoss(closing)
    /** The caller must verify a real Tor exit before invoking this recovery transition. */
    fun resetAfterVerifiedRecovery(): Boolean = state.resetAfterVerifiedRecovery()
}
