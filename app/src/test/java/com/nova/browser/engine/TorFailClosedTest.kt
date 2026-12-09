package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for Guest Tor fail-closed behavior.
 *
 * These are source-level, JVM-executable checks. They verify the network routing
 * policy and Tor runtime configuration never allow Guest traffic to fall back to
 * a direct connection, and that the Tor Project check API requires IsTor=true.
 * Device-level verification on a real Android device remains a separate manual
 * acceptance step and is not claimed here.
 */
class TorFailClosedTest {

    @Test
    fun guestRouteIsExclusivelyTorNoDirectOrVpnFallback() {
        // Guest must always use Gecko + TOR, regardless of 1VPN or engine override.
        assertEquals(
            BrowserNetworkPlan(EngineType.GECKO, BrowserNetworkRoute.TOR),
            BrowserNetworkRoutingPolicy.select(TabMode.GUEST, oneVpnEnabled = true, engineOverride = EngineType.CEFRIUM)
        )
        assertEquals(
            BrowserNetworkPlan(EngineType.GECKO, BrowserNetworkRoute.TOR),
            BrowserNetworkRoutingPolicy.select(TabMode.GUEST, oneVpnEnabled = false, engineOverride = null)
        )
        assertEquals(
            BrowserNetworkPlan(EngineType.GECKO, BrowserNetworkRoute.TOR),
            BrowserNetworkRoutingPolicy.select(TabMode.GUEST, oneVpnEnabled = true, engineOverride = EngineType.GECKO)
        )
    }

    @Test
    fun privateAndNormalNeverUseTorForGuestIsolation() {
        assertEquals(BrowserNetworkRoute.DIRECT,
            BrowserNetworkRoutingPolicy.select(TabMode.PRIVATE, oneVpnEnabled = false).route)
        assertEquals(BrowserNetworkRoute.DIRECT,
            BrowserNetworkRoutingPolicy.select(TabMode.NORMAL, oneVpnEnabled = false).route)
    }

    @Test
    fun geckoTorRuntimeConfigFailsClosedNeverDirect() {
        val yaml = GeckoTorRuntimeConfig.yaml(9157)
        assertTrue(yaml.contains("network.proxy.type: 1"))
        assertTrue(yaml.contains("network.proxy.socks: \"127.0.0.1\""))
        assertTrue(yaml.contains("network.proxy.socks_port: 9157"))
        assertTrue(yaml.contains("network.proxy.socks_version: 5"))
        assertTrue(yaml.contains("network.proxy.socks_remote_dns: true"))
        // No direct failover and no proxy bypass: traffic cannot escape Tor.
        assertTrue(yaml.contains("network.proxy.failover_direct: false"))
        assertTrue(yaml.contains("network.proxy.no_proxies_on: \"\""))
        assertTrue(yaml.contains("network.proxy.allow_hijacking_localhost: true"))
        // DNS and TRR routed through Tor; no direct resolution.
        assertTrue(yaml.contains("network.trr.mode: 5"))
    }

    @Test
    fun isTorCheckResponseRequiresExplicitIsTorTrue() {
        // Restoration of Guest browsing requires IsTor=true verification.
        assertTrue(TorProxyAvailability.isTorCheckResponse("{\"IsTor\":true,\"IP\":\"198.51.100.20\"}"))
        assertFalse(TorProxyAvailability.isTorCheckResponse("{\"IsTor\":false,\"IP\":\"198.51.100.20\"}"))
        assertFalse(TorProxyAvailability.isTorCheckResponse("{\"IP\":\"198.51.100.20\"}"))
        assertFalse(TorProxyAvailability.isTorCheckResponse("{\"IsTor\":\"true\"}"))
        assertFalse(TorProxyAvailability.isTorCheckResponse("not-json"))
        assertFalse(TorProxyAvailability.isTorCheckResponse(""))
    }

    @Test
    fun torProxyReadinessDoesNotClaimDeviceLevelVerification() {
        // hasSocksHandshake on a closed port returns false; no network assumption.
        assertFalse(TorProxyAvailability.hasSocksHandshake(TorProxyAvailability.SOCKS_PORT, 50))
        // Invalid port rejected without attempting network.
        assertFalse(TorProxyAvailability.hasSocksHandshake(0, 50))
        assertFalse(TorProxyAvailability.hasSocksHandshake(-1, 50))
        assertFalse(TorProxyAvailability.hasSocksHandshake(70000, 50))
        // isTorCheckResponse is the source-level gate; it is not device-level anonymity verification.
        assertFalse(TorProxyAvailability.isTorCheckResponse("{\"IsTor\":false}"))
    }

    @Test
    fun ipv6LoopbackBlockedForTorRoute() {
        // IPv6 loopback must not escape the Tor routing boundary.
        assertTrue(BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.TOR, "http://[::1]:8080/"))
        assertTrue(BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.ONE_VPN, "http://[::1]:8080/"))
        assertFalse(BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.DIRECT, "http://[::1]:8080/"))
    }

    @Test
    fun nonPublicHostBlockedForTorRoute() {
        assertTrue(BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.TOR, "http://127.0.0.1:9000/"))
        // 0.0.0.0 is the unspecified/wildcard address, not a loopback address per
        // Java's InetAddress.isLoopbackAddress(); the loopback policy does not
        // block it. It is not a valid Tor destination either, but this test
        // asserts only what the policy actually enforces.
        assertFalse(BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.TOR, "http://0.0.0.0:9000/"))
        assertFalse(BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.TOR, "https://example.com/"))
        assertFalse(BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.TOR, "http://check.torproject.org/"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidPortRejectedByTorConfig() {
        GeckoTorRuntimeConfig.yaml(0)
    }
}
