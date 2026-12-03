package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class BrowserNetworkRoutingPolicyTest {
    @Test
    fun torIsExclusiveToGuestMode() {
        val guest = BrowserNetworkRoutingPolicy.select(TabMode.GUEST, oneVpnEnabled = true, engineOverride = EngineType.GECKO)
        val normal = BrowserNetworkRoutingPolicy.select(TabMode.NORMAL, oneVpnEnabled = false)
        val private = BrowserNetworkRoutingPolicy.select(TabMode.PRIVATE, oneVpnEnabled = true, engineOverride = EngineType.CEFRIUM)

        assertEquals(BrowserNetworkPlan(EngineType.GECKO, BrowserNetworkRoute.TOR), guest)
        assertEquals(BrowserNetworkRoute.DIRECT, normal.route)
        assertEquals(BrowserNetworkPlan(EngineType.GECKO, BrowserNetworkRoute.DIRECT), private)
    }

    @Test
    fun oneVpnAlwaysUsesAuthenticatedCefriumProxyForRegularTabs() {
        val normal = BrowserNetworkRoutingPolicy.select(TabMode.NORMAL, oneVpnEnabled = true, engineOverride = EngineType.GECKO)
        val private = BrowserNetworkRoutingPolicy.select(TabMode.PRIVATE, oneVpnEnabled = true)

        assertEquals(BrowserNetworkPlan(EngineType.CEFRIUM, BrowserNetworkRoute.ONE_VPN), normal)
        assertEquals(BrowserNetworkRoute.DIRECT, private.route)
    }

    @Test
    fun regularTabsRespectExplicitGeckoEngineOverrideWhenVpnIsOff() {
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
        val engineId = "routing-test-engine"
        val generation = OneVpnProxyProvider.setActiveProfileHost(engineId, previous)
        assertEquals(true, OneVpnProxyProvider.isKnownHost(previous))
        val nextGeneration = OneVpnProxyProvider.updateActiveProfileHost(engineId, previous, next, generation) { true }
        assertEquals(true, nextGeneration != null)
        assertEquals(true, OneVpnProxyProvider.isKnownHost(next))
        assertEquals(false, OneVpnProxyProvider.isKnownHost(previous))
        assertEquals(null, OneVpnProxyProvider.updateActiveProfileHost(engineId, previous, "stale-nova-node.cloudburstcdn.com", generation) { true })
        OneVpnProxyProvider.clearActiveProfileHost(engineId, nextGeneration)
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
        val oldEngineId = "old-engine"
        val newEngineId = "new-engine"
        val oldGeneration = OneVpnProxyProvider.setActiveProfileHost(oldEngineId, "old-nova-node.cloudburstcdn.com")
        val newGeneration = OneVpnProxyProvider.setActiveProfileHost(newEngineId, "new-nova-node.cloudtimecdn.com")
        assertEquals(true, OneVpnProxyProvider.clearActiveProfileHost(oldEngineId, oldGeneration))
        assertEquals(true, OneVpnProxyProvider.isKnownHost("new-nova-node.cloudtimecdn.com"))
        assertEquals(true, OneVpnProxyProvider.clearActiveProfileHost(newEngineId, newGeneration))
        assertEquals(false, OneVpnProxyProvider.isKnownHost("new-nova-node.cloudtimecdn.com"))
    }


    @Test
    fun protectedRoutesBlockLoopbackButDirectBrowsingDoesNot() {
        assertEquals(true, BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.TOR, "http://localhost:8080/"))
        assertEquals(true, BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.TOR, "http://LOCALHOST.:8080/"))
        assertEquals(true, BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.ONE_VPN, "http://LOCALHOST:8080/"))
        assertEquals(true, BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.ONE_VPN, "http://127.0.0.1:9000/"))
        assertEquals(true, BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.TOR, "http://[::1]:8080/"))
        assertEquals(false, BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.DIRECT, "http://127.0.0.1:9000/"))
        assertEquals(false, BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.TOR, "https://example.com/"))
    }


    @Test
    fun torProbeExceptionReturnsUnavailableOnCallbackExecutor() {
        val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
        val callbackExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "tor-probe-error-callback") }
        val latch = java.util.concurrent.CountDownLatch(1)
        val result = java.util.concurrent.atomic.AtomicReference<Boolean>()
        val callbackThread = java.util.concurrent.atomic.AtomicReference<String>()
        try {
            TorProxyAvailability.checkAsync(worker, callbackExecutor, probe = { throw IllegalStateException("probe failed") }) { ready ->
                result.set(ready)
                callbackThread.set(Thread.currentThread().name)
                latch.countDown()
            }
            assertEquals(true, latch.await(3, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(false, result.get())
            assertEquals("tor-probe-error-callback", callbackThread.get())
        } finally {
            worker.shutdownNow()
            callbackExecutor.shutdownNow()
        }
    }

}
