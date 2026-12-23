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
        assertTrue(yaml.contains("network.proxy.http: \"127.0.0.1\""))
        assertTrue(yaml.contains("network.proxy.http_port: 9157"))
        assertTrue(yaml.contains("network.proxy.ssl: \"127.0.0.1\""))
        assertTrue(yaml.contains("network.proxy.ssl_port: 9157"))
        assertFalse(yaml.contains("network.proxy.socks_port"))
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
        // 0.0.0.0 (unspecified) is now blocked for Tor routes; it must not slip
        // through as a valid destination.
        assertTrue(BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.TOR, "http://0.0.0.0:9000/"))
        assertFalse(BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.TOR, "https://example.com/"))
        assertFalse(BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.TOR, "http://check.torproject.org/"))
        // DIRECT routes are not blocked by policy.
        assertFalse(BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.DIRECT, "http://0.0.0.0:9000/"))
    }

    @Test
    fun blocksNonPublicDestinationBlocksPrivateLinkLocalUnspecifiedAndMappedIPv4() {
        // IPv4 loopback and unspecified.
        assertTrue(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "http://127.0.0.1:9000/"))
        assertTrue(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "http://0.0.0.0:9000/"))
        assertTrue(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "http://[::]:8080/"))
        assertTrue(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "http://[::1]:8080/"))
        // IPv4 private ranges.
        assertTrue(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "http://10.0.0.1/"))
        assertTrue(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "http://172.16.0.1/"))
        assertTrue(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "http://192.168.1.1/"))
        assertTrue(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "http://169.254.1.1/"))
        // IPv6 unique-local and link-local.
        assertTrue(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "http://[fc00::1]:8080/"))
        assertTrue(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "http://[fd00::1]:8080/"))
        assertTrue(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "http://[fe80::1]:8080/"))
        // IPv4-mapped IPv6 wrapping a loopback / private address.
        assertTrue(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "http://[::ffff:127.0.0.1]:8080/"))
        assertTrue(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "http://[::ffff:10.0.0.1]:8080/"))
        // Localhost hostnames and subdomains.
        assertTrue(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "http://localhost/"))
        // "localhost.example" is a public-sounding domain (registered domain
        // "example"), not a loopback reference; only localhost/*.localhost are
        // blocked by name to avoid breaking legitimate traffic.
        assertFalse(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "http://localhost.example/"))
        assertTrue(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "http://foo.localhost/"))
        assertTrue(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "http://box.local/"))
        // Malformed / host-less URLs are blocked.
        assertTrue(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "not-a-url"))
        assertTrue(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "ftp://example.com/"))
        assertTrue(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "http:///"))
        // Public destinations are allowed (Tor route enforces the proxy).
        assertFalse(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "https://example.com/"))
        assertFalse(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.TOR, "http://check.torproject.org/"))
        // DIRECT routes are not blocked by policy.
        assertFalse(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.DIRECT, "http://127.0.0.1/"))
        // 1VPN is also a protected route.
        assertTrue(BrowserNetworkRoutingPolicy.blocksNonPublicDestination(BrowserNetworkRoute.ONE_VPN, "http://10.0.0.1/"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidPortRejectedByTorConfig() {
        GeckoTorRuntimeConfig.yaml(0)
    }
}
