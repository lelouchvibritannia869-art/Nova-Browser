package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class BrowserNetworkRoutingPolicyTest {
    @Test
    fun torIsExclusiveToGuestMode() {
        val guest = BrowserNetworkRoutingPolicy.select(TabMode.GUEST, oneVpnEnabled = true, engineOverride = EngineType.GECKO)
        val normal = BrowserNetworkRoutingPolicy.select(TabMode.NORMAL, oneVpnEnabled = false)
        val private = BrowserNetworkRoutingPolicy.select(TabMode.PRIVATE, oneVpnEnabled = true, engineOverride = EngineType.CEFRIUM)

        assertEquals(BrowserNetworkPlan(EngineType.CEFRIUM, BrowserNetworkRoute.TOR), guest)
        assertEquals(BrowserNetworkRoute.DIRECT, normal.route)
        assertEquals(BrowserNetworkPlan(EngineType.GECKO, BrowserNetworkRoute.DIRECT), private)
    }

    @Test
    fun oneVpnForcesSupportedEngineForRegularTabsOnly() {
        val normal = BrowserNetworkRoutingPolicy.select(TabMode.NORMAL, oneVpnEnabled = true, engineOverride = EngineType.GECKO)
        val private = BrowserNetworkRoutingPolicy.select(TabMode.PRIVATE, oneVpnEnabled = true)

        assertEquals(BrowserNetworkPlan(EngineType.CEFRIUM, BrowserNetworkRoute.ONE_VPN), normal)
        assertEquals(BrowserNetworkRoute.DIRECT, private.route)
    }

    @Test
    fun manualEngineOverrideStillWorksWhenVpnIsOff() {
        val normal = BrowserNetworkRoutingPolicy.select(TabMode.NORMAL, oneVpnEnabled = false, engineOverride = EngineType.GECKO)
        assertEquals(BrowserNetworkPlan(EngineType.GECKO, BrowserNetworkRoute.DIRECT), normal)
    }
    @Test
    fun ephemeralEnginesAreNotEvictedWhileTheirTabsRemainOpen() {
        assertEquals(false, BrowserEngineEvictionPolicy.canEvict(TabMode.GUEST, isActive = false))
        assertEquals(false, BrowserEngineEvictionPolicy.canEvict(TabMode.PRIVATE, isActive = false))
        assertEquals(true, BrowserEngineEvictionPolicy.canEvict(TabMode.NORMAL, isActive = false))
        assertEquals(false, BrowserEngineEvictionPolicy.canEvict(TabMode.NORMAL, isActive = true))
    }

    @Test
    fun activeProxyHostRemainsTrustedUntilProfileSwitchSucceeds() {
        val previous = "old-nova-node.cloudburstcdn.com"
        val next = "new-nova-node.cloudtimecdn.com"
        val generation = OneVpnProxyProvider.setActiveProfileHost(previous)
        assertEquals(true, OneVpnProxyProvider.isKnownHost(previous))
        val nextGeneration = OneVpnProxyProvider.updateActiveProfileHost(previous, next, generation) { true }
        assertEquals(true, nextGeneration != null)
        assertEquals(true, OneVpnProxyProvider.isKnownHost(next))
        assertEquals(false, OneVpnProxyProvider.isKnownHost(previous))
        assertEquals(null, OneVpnProxyProvider.updateActiveProfileHost(previous, "stale-nova-node.cloudburstcdn.com", generation) { true })
        OneVpnProxyProvider.clearActiveProfileHost()
    }

    @Test
    fun torProbeRunsOnWorkerAndReturnsOnCallbackExecutor() {
        val callerThread = Thread.currentThread()
        val worker = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "tor-probe-worker") }
        val callbackExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "tor-probe-callback") }
        val latch = java.util.concurrent.CountDownLatch(1)
        val probeThread = java.util.concurrent.atomic.AtomicReference<Thread>()
        val callbackThread = java.util.concurrent.atomic.AtomicReference<Thread>()
        try {
            TorProxyAvailability.checkAsync(worker, callbackExecutor, probe = {
                probeThread.set(Thread.currentThread())
                true
            }) { ready ->
                assertEquals(true, ready)
                callbackThread.set(Thread.currentThread())
                latch.countDown()
            }
            assertEquals(true, latch.await(3, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(false, probeThread.get() === callerThread)
            assertEquals("tor-probe-callback", callbackThread.get().name)
        } finally {
            worker.shutdownNow()
            callbackExecutor.shutdownNow()
        }
    }

    @Test
    fun torProbeFailureReturnsUnavailable() {
        val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
        val callbackExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
        val latch = java.util.concurrent.CountDownLatch(1)
        val result = java.util.concurrent.atomic.AtomicReference<Boolean>()
        try {
            TorProxyAvailability.checkAsync(worker, callbackExecutor, probe = { false }) { ready ->
                result.set(ready)
                latch.countDown()
            }
            assertEquals(true, latch.await(3, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(false, result.get())
        } finally {
            worker.shutdownNow()
            callbackExecutor.shutdownNow()
        }
    }

    @Test
    fun closingAnOldVpnEngineCannotClearAReplacementProfile() {
        val oldGeneration = OneVpnProxyProvider.setActiveProfileHost("old-nova-node.cloudburstcdn.com")
        val newGeneration = OneVpnProxyProvider.setActiveProfileHost("new-nova-node.cloudtimecdn.com")
        assertEquals(false, OneVpnProxyProvider.clearActiveProfileHost(oldGeneration))
        assertEquals(true, OneVpnProxyProvider.isKnownHost("new-nova-node.cloudtimecdn.com"))
        assertEquals(true, OneVpnProxyProvider.clearActiveProfileHost(newGeneration))
        assertEquals(false, OneVpnProxyProvider.isKnownHost("new-nova-node.cloudtimecdn.com"))
    }

}
