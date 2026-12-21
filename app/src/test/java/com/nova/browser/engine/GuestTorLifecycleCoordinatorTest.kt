package com.nova.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestTorLifecycleCoordinatorTest {
    @Test fun lossIsAcceptedOnceAndRecoveryResetsOnlyAfterExplicitVerification() {
        val coordinator = GuestTorLifecycleCoordinator()
        assertFalse(coordinator.torLost)
        assertTrue(coordinator.beginLoss(closing = false))
        assertTrue(coordinator.torLost)
        assertFalse(coordinator.beginLoss(closing = false))
        assertTrue(coordinator.resetAfterVerifiedRecovery())
        assertFalse(coordinator.torLost)
        assertFalse(coordinator.resetAfterVerifiedRecovery())
    }

    @Test fun closingActivityCannotEnterLossState() {
        val coordinator = GuestTorLifecycleCoordinator()
        assertFalse(coordinator.beginLoss(closing = true))
        assertFalse(coordinator.torLost)
    }
}
