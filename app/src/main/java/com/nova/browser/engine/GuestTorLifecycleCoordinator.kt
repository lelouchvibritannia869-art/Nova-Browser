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
    private val ownerLock = Any()
    private var ownerGeneration = 0L
    private var ownerActive = false
    private var defaultNetworkKey: String? = null

    val torLost: Boolean get() = state.torLost

    /** A new Activity instance always gets a new owner token; no relay state is restored. */
    fun attachOwner(): Long = synchronized(ownerLock) {
        ownerGeneration += 1L
        ownerActive = true
        defaultNetworkKey = null
        ownerGeneration
    }

    fun isOwnerCurrent(owner: Long): Boolean = synchronized(ownerLock) {
        ownerActive && ownerGeneration == owner
    }

    /** Returns true only when a previously observed default network was replaced. */
    fun onDefaultNetworkAvailable(owner: Long, networkKey: String): Boolean = synchronized(ownerLock) {
        if (!ownerActive || ownerGeneration != owner || networkKey.isBlank()) return@synchronized false
        val changed = defaultNetworkKey != null && defaultNetworkKey != networkKey
        defaultNetworkKey = networkKey
        changed
    }

    /** A late onLost for the old network must not invalidate a newer default network. */
    fun onDefaultNetworkLost(owner: Long, networkKey: String): Boolean = synchronized(ownerLock) {
        if (!ownerActive || ownerGeneration != owner || defaultNetworkKey != networkKey) return@synchronized false
        defaultNetworkKey = null
        true
    }

    fun isCurrentDefaultNetwork(owner: Long, networkKey: String): Boolean = synchronized(ownerLock) {
        ownerActive && ownerGeneration == owner && defaultNetworkKey == networkKey
    }

    /** Invalidates every callback retained by an Activity that is being destroyed. */
    fun closeOwner(owner: Long): Boolean = synchronized(ownerLock) {
        if (!ownerActive || ownerGeneration != owner) return@synchronized false
        ownerActive = false
        ownerGeneration += 1L
        defaultNetworkKey = null
        true
    }

    val isOwnerActive: Boolean get() = synchronized(ownerLock) { ownerActive }
    fun beginLoss(closing: Boolean): Boolean = state.beginLoss(closing)
    fun resetAfterVerifiedRecovery(verifiedExit: VerifiedGuestTorExit): Boolean =
        state.resetAfterVerifiedRecovery(verifiedExit)
}
