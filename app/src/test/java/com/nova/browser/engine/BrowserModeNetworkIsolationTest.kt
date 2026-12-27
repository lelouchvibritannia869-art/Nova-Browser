package com.nova.browser.engine

import com.nova.browser.ai.AiProviderRequestPolicy
import com.nova.browser.ai.IsolatedAgentDownloadRoutePolicy
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cross-mode regression coverage for engine, route, download, AI and profile boundaries. */
class BrowserModeNetworkIsolationTest {
    @Test
    fun guestAlwaysUsesGeckoAndTorRegardlessOfNormalModeOverrides() {
        assertEquals(
            BrowserNetworkPlan(EngineType.GECKO, BrowserNetworkRoute.TOR),
            BrowserNetworkRoutingPolicy.select(TabMode.GUEST, oneVpnEnabled = true, engineOverride = EngineType.CEFRIUM)
        )
        assertEquals(
            BrowserNetworkPlan(EngineType.GECKO, BrowserNetworkRoute.TOR),
            BrowserNetworkRoutingPolicy.select(TabMode.GUEST, oneVpnEnabled = false, engineOverride = EngineType.GECKO)
        )
    }

    @Test
    fun privateAlwaysUsesGeckoAndNeverInheritsGuestTorOrOneVpn() {
        assertEquals(
            BrowserNetworkPlan(EngineType.GECKO, BrowserNetworkRoute.DIRECT),
            BrowserNetworkRoutingPolicy.select(TabMode.PRIVATE, oneVpnEnabled = true, engineOverride = EngineType.CEFRIUM)
        )
    }

    @Test
    fun normalPrefersCefriumAndSupportsGeckoFallback() {
        assertEquals(EngineType.CEFRIUM, EngineSelectionPolicy.preferredEngine(TabMode.NORMAL))
        assertEquals(
            BrowserNetworkPlan(EngineType.CEFRIUM, BrowserNetworkRoute.DIRECT),
            BrowserNetworkRoutingPolicy.select(TabMode.NORMAL, oneVpnEnabled = false)
        )
        assertEquals(
            BrowserNetworkPlan(EngineType.GECKO, BrowserNetworkRoute.DIRECT),
            BrowserNetworkRoutingPolicy.select(TabMode.NORMAL, oneVpnEnabled = false, engineOverride = EngineType.GECKO)
        )
    }

    @Test
    fun oneVpnIsOnlyTheNormalBrowserProxyAndNeverReplacesGuestTor() {
        assertEquals(
            BrowserNetworkPlan(EngineType.CEFRIUM, BrowserNetworkRoute.ONE_VPN),
            BrowserNetworkRoutingPolicy.select(TabMode.NORMAL, oneVpnEnabled = true, engineOverride = EngineType.GECKO)
        )
        assertEquals(BrowserNetworkRoute.DIRECT,
            BrowserNetworkRoutingPolicy.select(TabMode.PRIVATE, oneVpnEnabled = true).route)
        assertEquals(BrowserNetworkRoute.TOR,
            BrowserNetworkRoutingPolicy.select(TabMode.GUEST, oneVpnEnabled = true).route)
    }

    @Test
    fun cefriumDownloadCoordinatorCannotHandleTorTraffic() {
        assertFalse(CefriumDownloadPolicy.isAllowed(BrowserNetworkRoute.TOR, isShuttingDown = false))
        assertTrue(CefriumDownloadPolicy.isAllowed(BrowserNetworkRoute.DIRECT, isShuttingDown = false))
        assertTrue(CefriumDownloadPolicy.isAllowed(BrowserNetworkRoute.ONE_VPN, isShuttingDown = false))
        assertFalse(CefriumDownloadPolicy.isAllowed(BrowserNetworkRoute.DIRECT, isShuttingDown = true))
    }

    @Test
    fun guestManagedDownloadsRequireVerifiedTorAndNeverFallBackToDirect() {
        val proxy = IsolatedAgentDownloadRoutePolicy.createProxy(
            isGuest = true, torSocksPort = 9150, isTorReady = true, isTorBound = true
        ) { port, timeout -> port == 9150 && timeout == 1_000 }
        assertEquals(Proxy.Type.SOCKS, proxy.type())
        assertEquals(9150, (proxy.address() as InetSocketAddress).port)
        assertTrue((proxy.address() as InetSocketAddress).address.isLoopbackAddress)
    }

    @Test
    fun guestManagedDownloadsFailClosedWhenTorIsUnavailable() {
        val failure = runCatching {
            IsolatedAgentDownloadRoutePolicy.createProxy(
                isGuest = true, torSocksPort = 9150, isTorReady = false, isTorBound = true
            ) { _, _ -> true }
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
    }

    @Test
    fun privateManagedDownloadsRemainDirectAndDoNotInheritTor() {
        val proxy = IsolatedAgentDownloadRoutePolicy.createProxy(
            isGuest = false, torSocksPort = null, isTorReady = false, isTorBound = false
        ) { _, _ -> false }
        assertEquals(Proxy.NO_PROXY, proxy)
    }

    @Test
    fun guestAiRequestsRequireAnExplicitLoopbackSocksProxy() {
        val torProxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", 9150))
        assertFalse(AiProviderRequestPolicy.canSend(TabMode.GUEST, true, true))
        assertFalse(AiProviderRequestPolicy.canSend(TabMode.GUEST, true, true, hasTorProxy = false))
        assertTrue(AiProviderRequestPolicy.canSend(TabMode.GUEST, true, true, hasTorProxy = true))
        assertTrue(AiProviderRequestPolicy.isLocalTorSocksProxy(torProxy))
        assertFalse(AiProviderRequestPolicy.isLocalTorSocksProxy(Proxy.NO_PROXY))
        assertTrue(AiProviderRequestPolicy.canSend(TabMode.PRIVATE, true, true, hasTorProxy = false))
    }

    @Test
    fun guestGeckoRuntimeConfigurationHasNoDirectFallbackOrProxyBypass() {
        val config = GeckoTorRuntimeConfig.yaml(9150)
        assertTrue(config.contains("network.proxy.failover_direct: false"))
        assertTrue(config.contains("network.proxy.no_proxies_on: \"\""))
        assertTrue(config.contains("network.proxy.http_port: 9150"))
        assertTrue(config.contains("network.proxy.ssl_port: 9150"))
        assertTrue(config.contains("network.trr.mode: 5"))
        assertTrue(config.contains("network.dns.disableIPv6: true"))
    }

    @Test
    fun privateAndGuestSessionsReceiveDifferentProfileDirectories() {
        val cache = File(System.getProperty("java.io.tmpdir"), "nova-isolated-profiles-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val privateProfile = IsolatedGeckoProfilePolicy.newProfileDirectory(cache)
            val guestProfile = IsolatedGeckoProfilePolicy.newProfileDirectory(cache)
            assertNotEquals(privateProfile.canonicalPath, guestProfile.canonicalPath)
            assertEquals(cache.canonicalPath, privateProfile.parentFile?.canonicalPath)
            assertEquals(cache.canonicalPath, guestProfile.parentFile?.canonicalPath)
        } finally {
            cache.deleteRecursively()
        }
    }

    @Test
    fun staleProfileCleanupRunsOnceAndCannotDeleteASecondActiveSession() {
        val cache = File(System.getProperty("java.io.tmpdir"), "nova-isolated-cleanup-${UUID.randomUUID()}").apply { mkdirs() }
        val processGuard = AtomicBoolean(false)
        try {
            val stale = File(cache, "nova-gecko-profile-stale").apply { mkdirs() }
            IsolatedGeckoArtifactCleanup.cleanupOnce(cache, processGuard)
            assertFalse(stale.exists())

            val active = File(cache, "nova-gecko-profile-active").apply { mkdirs() }
            IsolatedGeckoArtifactCleanup.cleanupOnce(cache, processGuard)
            assertTrue(active.exists())
        } finally {
            cache.deleteRecursively()
        }
    }
}
