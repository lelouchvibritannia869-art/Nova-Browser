package com.nova.browser.engine

import org.junit.Assert.assertEquals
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


    @Test fun recreatedActivityGetsFreshOwnerAndOldCallbacksCannotAffectIt() {
        val coordinator = GuestTorLifecycleCoordinator()
        val oldOwner = coordinator.attachOwner()
        assertTrue(coordinator.isOwnerCurrent(oldOwner))
        assertFalse(coordinator.onDefaultNetworkAvailable(oldOwner, "network-A"))
        assertTrue(coordinator.closeOwner(oldOwner))

        val newOwner = coordinator.attachOwner()
        assertTrue(newOwner > oldOwner)
        assertFalse(coordinator.isOwnerCurrent(oldOwner))
        assertTrue(coordinator.isOwnerCurrent(newOwner))
        assertFalse(coordinator.onDefaultNetworkLost(oldOwner, "network-A"))
        assertFalse(coordinator.onDefaultNetworkAvailable(oldOwner, "network-stale"))
        assertFalse(coordinator.onDefaultNetworkLost(newOwner, "network-A"))
    }

    @Test fun defaultNetworkReplacementIgnoresLateLossFromPreviousNetwork() {
        val coordinator = GuestTorLifecycleCoordinator()
        val owner = coordinator.attachOwner()
        assertFalse(coordinator.onDefaultNetworkAvailable(owner, "wifi"))
        assertTrue(coordinator.isCurrentDefaultNetwork(owner, "wifi"))
        assertTrue(coordinator.onDefaultNetworkAvailable(owner, "cellular"))
        assertFalse(coordinator.onDefaultNetworkLost(owner, "wifi"))
        assertTrue(coordinator.isCurrentDefaultNetwork(owner, "cellular"))
        assertTrue(coordinator.onDefaultNetworkLost(owner, "cellular"))
        assertFalse(coordinator.isCurrentDefaultNetwork(owner, "cellular"))
    }

    @Test fun concurrentOwnerShutdownIsIdempotentAndRejectsQueuedCallbacks() {
        val coordinator = GuestTorLifecycleCoordinator()
        val owner = coordinator.attachOwner()
        val start = java.util.concurrent.CountDownLatch(1)
        val results = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
        val closers = (1..8).map {
            Thread {
                start.await()
                results += coordinator.closeOwner(owner)
            }.apply { start() }
        }
        start.countDown()
        closers.forEach { it.join(1_000) }
        assertFalse(closers.any { it.isAlive })
        assertEquals(1, results.count { it })
        assertFalse(coordinator.isOwnerCurrent(owner))
        assertFalse(coordinator.onDefaultNetworkAvailable(owner, "late-network"))
    }

    @Test fun invalidNetworkKeysAndStaleOwnerCannotChangeCurrentNetwork() {
        val coordinator = GuestTorLifecycleCoordinator()
        val owner = coordinator.attachOwner()
        assertFalse(coordinator.onDefaultNetworkAvailable(owner, ""))
        assertFalse(coordinator.onDefaultNetworkAvailable(owner + 1, "wrong-owner"))
        assertFalse(coordinator.isCurrentDefaultNetwork(owner, "wrong-owner"))
    }


    @Test fun processRecreationStartsWithFreshOwnerAndNoRestoredNetworkIdentity() {
        val previousProcess = GuestTorLifecycleCoordinator()
        val oldOwner = previousProcess.attachOwner()
        previousProcess.onDefaultNetworkAvailable(oldOwner, "old-process-network")
        previousProcess.beginLoss(closing = false)
        assertTrue(previousProcess.closeOwner(oldOwner))

        val recreatedProcess = GuestTorLifecycleCoordinator()
        val newOwner = recreatedProcess.attachOwner()
        assertTrue(recreatedProcess.isOwnerCurrent(newOwner))
        assertFalse(recreatedProcess.torLost)
        assertFalse(recreatedProcess.isCurrentDefaultNetwork(newOwner, "old-process-network"))
        assertFalse(recreatedProcess.onDefaultNetworkLost(oldOwner, "old-process-network"))
    }

    @Test fun invalidSocksPortCannotRepresentVerifiedExit() {
        var rejected = false
        try { VerifiedGuestTorExit(0) } catch (_: IllegalArgumentException) { rejected = true }
        assertTrue(rejected)
    }
}
