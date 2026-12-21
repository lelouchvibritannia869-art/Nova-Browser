package com.nova.browser.engine

/**
 * Thread-safe Guest Tor fail-closed transition state. Android service and Gecko
 * lifecycle effects stay with the Activity; this class owns only transition
 * flags so loss and recovery rules can be tested without Android.
 */
internal class GuestTorIsolationState {
    private val lock = Any()

    @Volatile
    private var lost = false

    @Volatile
    private var lossHandled = false

    @Volatile
    private var navigationSuspended = false

    val torLost: Boolean get() = lost
    val torLossHandled: Boolean get() = lossHandled
    val guestNavigationSuspended: Boolean get() = navigationSuspended

    /** Returns true only for the first loss event while the owner is active. */
    fun beginLoss(closing: Boolean): Boolean = synchronized(lock) {
        if (lossHandled || closing) {
            false
        } else {
            lossHandled = true
            lost = true
            navigationSuspended = true
            true
        }
    }

    /** Must be called only after a fresh Tor exit has been verified. */
    fun resetAfterVerifiedRecovery(verifiedExit: VerifiedGuestTorExit): Boolean = synchronized(lock) {
        if (verifiedExit.socksPort !in 1..65_535 || !lost && !lossHandled && !navigationSuspended) {
            false
        } else {
            lost = false
            lossHandled = false
            navigationSuspended = false
            true
        }
    }
}
