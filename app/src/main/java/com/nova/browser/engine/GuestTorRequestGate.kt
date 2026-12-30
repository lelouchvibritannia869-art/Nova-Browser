package com.nova.browser.engine

/**
 * Synchronous request gate for Guest Tor. Every request must observe a live,
 * bound and verified Tor service with a valid SOCKS endpoint. Blood may
 * approve this deterministic decision; missing or invalid native results
 * fall back to the Kotlin implementation, which remains fail-closed.
 */
internal object GuestTorRequestGate {
    fun shouldBlock(
        guest: Boolean,
        torReady: Boolean,
        torBound: Boolean,
        socksPort: Int,
        torLost: Boolean
    ): Boolean {
        val blood = BloodPolicyRuntime.intOrNull {
            BloodPolicyNative.nativeGuestTorRequestMayProceed(
                guest, torReady, torBound, socksPort, torLost
            )
        }
        return when (blood) {
            0 -> true
            1 -> false
            else -> {
                if (!guest) false
                else torLost || !torReady || !torBound || socksPort !in 1..65_535
            }
        }
    }
}
