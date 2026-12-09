package com.nova.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserNetworkLoopbackPolicyTest {
    @Test fun protectedRoutesRejectLocalhostAndIpv4Loopback() {
        assertTrue(BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.TOR, "http://localhost/"))
        assertTrue(BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.ONE_VPN, "http://127.0.0.1/"))
        assertTrue(BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.TOR, "http://127.0.0.2/"))
    }

    @Test fun protectedRoutesRejectIpv6LoopbackAndLeaveDirectBrowsingUnchanged() {
        assertTrue(BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.TOR, "http://[::1]/"))
        assertFalse(BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.DIRECT, "http://127.0.0.1/"))
    }

    @Test fun loopbackPolicyBlocksUnspecifiedAndMalformed() {
        assertTrue(BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.TOR, "http://0.0.0.0/"))
        assertTrue(BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.TOR, "http://::/"))
        assertTrue(BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.TOR, "not-a-url"))
        assertTrue(BrowserNetworkRoutingPolicy.blocksLoopbackDestination(BrowserNetworkRoute.TOR, "http:///"))
    }
}
