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

    @Test fun oneVpnUsesLoopbackSocksAndNeverFallsBackDirect() {
        val yaml = GeckoTorRuntimeConfig.oneVpnYaml(49123)
        assertTrue(yaml.contains("network.proxy.type.int: 1"))
        assertTrue(yaml.contains("network.proxy.socks.string: \"127.0.0.1\""))
        assertTrue(yaml.contains("network.proxy.socks_port.int: 49123"))
        assertTrue(yaml.contains("network.proxy.socks_version.int: 5"))
        assertTrue(yaml.contains("network.proxy.socks_remote_dns.boolean: true"))
        assertTrue(yaml.contains("network.proxy.failover_direct.boolean: false"))
        assertTrue(yaml.contains("network.proxy.no_proxies_on.string: \"\""))
        assertTrue(yaml.contains("network.trr.mode.int: 5"))
        assertTrue(yaml.contains("media.peerconnection.enabled.boolean: false"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun oneVpnRejectsInvalidPort() {
        GeckoTorRuntimeConfig.oneVpnYaml(0)
    }
}
