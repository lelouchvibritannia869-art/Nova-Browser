package com.nova.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestTorLifecycleCoordinatorTest {
    @Test fun recoveryRequiresVerifiedExitProofAndResetsOnlyOnce() {
        val coordinator = GuestTorLifecycleCoordinator()
        assertFalse(coordinator.torLost)
        assertTrue(coordinator.beginLoss(closing = false))
        assertTrue(coordinator.torLost)
        assertFalse(coordinator.beginLoss(closing = false))
        assertTrue(coordinator.resetAfterVerifiedRecovery(VerifiedGuestTorExit(9050)))
        assertFalse(coordinator.torLost)
        assertFalse(coordinator.resetAfterVerifiedRecovery(VerifiedGuestTorExit(9050)))
    }

    @Test fun closingActivityCannotEnterLossState() {
        val coordinator = GuestTorLifecycleCoordinator()
        assertFalse(coordinator.beginLoss(closing = true))
        assertFalse(coordinator.torLost)
    }

    @Test fun invalidSocksPortCannotRepresentVerifiedExit() {
        var rejected = false
        try { VerifiedGuestTorExit(0) } catch (_: IllegalArgumentException) { rejected = true }
        assertTrue(rejected)
    }
}
