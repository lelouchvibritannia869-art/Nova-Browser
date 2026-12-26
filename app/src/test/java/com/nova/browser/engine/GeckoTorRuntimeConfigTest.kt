package com.nova.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeckoTorRuntimeConfigTest {
    @Test
    fun torProxyIsSocks5AndFailsClosed() {
        val y = GeckoTorRuntimeConfig.yaml(9157)
        assertTrue(y.contains("network.proxy.type: 1"))
        assertTrue(y.contains("network.proxy.socks_port: 9157"))
        assertTrue(y.contains("network.proxy.socks_version: 5"))
        assertTrue(y.contains("network.proxy.socks_remote_dns: true"))
        assertTrue(y.contains("network.proxy.failover_direct: false"))
        assertTrue(y.contains("network.proxy.no_proxies_on: \"\""))
        assertTrue(y.contains("network.proxy.allow_hijacking_localhost: true"))
        assertFalse(y.contains(".int:"))
        assertFalse(y.contains(".string:"))
        assertFalse(y.contains(".boolean:"))
        assertTrue(y.contains("network.trr.mode: 5"))
        assertTrue(y.contains("network.dns.disablePrefetch: true"))
        assertTrue(y.contains("network.prefetch-next: false"))
        assertTrue(y.contains("network.predictor.enabled: false"))
        assertTrue(y.contains("network.http.speculative-parallel-limit: 0"))
        assertTrue(y.contains("network.http.http3.enable: false"))
        assertTrue(y.contains("media.peerconnection.enabled: false"))
        assertTrue(y.contains("privacy.resistFingerprinting: true"))
        assertTrue(y.contains("privacy.firstparty.isolate: true"))
    }

    @Test
    fun torRouteTrimsCrossOriginReferrersAndHidesOnionSources() {
        val y = GeckoTorRuntimeConfig.yaml(9157)
        assertTrue(y.contains("network.http.referer.hideOnionSource: true"))
        assertTrue(y.contains("network.http.referer.trimmingPolicy: 2"))
        assertTrue(y.contains("network.http.referer.XOriginTrimmingPolicy: 2"))
    }

    @Test
    fun oneVpnUsesLoopbackSocksAndNeverFallsBackDirect() {
        val yaml = GeckoTorRuntimeConfig.oneVpnYaml(49123)
        assertTrue(yaml.contains("network.proxy.type: 1"))
        assertTrue(yaml.contains("network.proxy.socks: \"127.0.0.1\""))
        assertTrue(yaml.contains("network.proxy.socks_port: 49123"))
        assertTrue(yaml.contains("network.proxy.socks_version: 5"))
        assertTrue(yaml.contains("network.proxy.socks_remote_dns: true"))
        assertTrue(yaml.contains("network.proxy.failover_direct: false"))
        assertTrue(yaml.contains("network.proxy.no_proxies_on: \"\""))
        assertTrue(yaml.contains("network.proxy.allow_hijacking_localhost: true"))
        assertTrue(yaml.contains("media.peerconnection.enabled: false"))
        assertFalse(yaml.contains(".int:"))
        assertFalse(yaml.contains(".string:"))
        assertFalse(yaml.contains(".boolean:"))
        assertTrue(yaml.contains("network.trr.mode: 5"))
        assertTrue(yaml.contains("media.peerconnection.enabled: false"))
        assertFalse(yaml.contains("network.http.referer.hideOnionSource: true"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidPortRejected() {
        GeckoTorRuntimeConfig.yaml(0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun oneVpnRejectsInvalidPort() {
        GeckoTorRuntimeConfig.oneVpnYaml(0)
    }
}
