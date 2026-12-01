package com.nova.browser.engine
import org.junit.Assert.assertTrue
import org.junit.Test
class GeckoTorRuntimeConfigTest {
    @Test fun torProxyIsSocks5AndFailsClosed() {
        val y = GeckoTorRuntimeConfig.yaml(9157)
        assertTrue(y.contains("network.proxy.type.int: 1"))
        assertTrue(y.contains("network.proxy.socks_port.int: 9157"))
        assertTrue(y.contains("network.proxy.socks_version.int: 5"))
        assertTrue(y.contains("network.proxy.socks_remote_dns.boolean: true"))
        assertTrue(y.contains("network.proxy.failover_direct.boolean: false"))
        assertTrue(y.contains("network.proxy.no_proxies_on.string: \"\""))
        assertTrue(y.contains("network.trr.mode.int: 5"))
        assertTrue(y.contains("media.peerconnection.enabled.boolean: false"))
    }
    @Test(expected = IllegalArgumentException::class) fun invalidPortRejected() {
        GeckoTorRuntimeConfig.yaml(0)
    }
}
