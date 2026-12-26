package com.nova.browser.engine

internal object GeckoTorRuntimeConfig {
    fun yaml(port: Int): String {
        require(port in 1..65535)
        return """
            prefs:
              network.proxy.type: 1
              network.proxy.http: "127.0.0.1"
              network.proxy.http_port: $port
              network.proxy.ssl: "127.0.0.1"
              network.proxy.ssl_port: $port
              network.proxy.share_proxy_settings: true
              network.proxy.no_proxies_on: ""
              network.proxy.allow_hijacking_localhost: true
              network.proxy.failover_direct: false
              network.trr.mode: 5
              network.dns.disablePrefetch: true
              network.dns.disableIPv6: true
              network.prefetch-next: false
              network.predictor.enabled: false
              network.http.speculative-parallel-limit: 0
              network.http.http3.enable: false
              network.http.altsvc.enabled: false
              network.http.referer.hideOnionSource: true
              network.http.referer.trimmingPolicy: 2
              network.http.referer.XOriginPolicy: 2
              network.http.referer.XOriginTrimmingPolicy: 2
              media.peerconnection.enabled: false
              privacy.resistFingerprinting: true
              privacy.firstparty.isolate: true
        """.trimIndent() + "\n"
    }

    fun oneVpnYaml(port: Int): String {
        require(port in 1..65535)
        return """
            prefs:
              network.proxy.type: 1
              network.proxy.socks: "127.0.0.1"
              network.proxy.socks_port: $port
              network.proxy.socks_version: 5
              network.proxy.socks_remote_dns: true
              network.proxy.no_proxies_on: ""
              network.proxy.allow_hijacking_localhost: true
              network.proxy.failover_direct: false
              network.trr.mode: 5
              network.dns.disablePrefetch: true
              network.prefetch-next: false
              network.http.speculative-parallel-limit: 0
              network.http.http3.enable: false
              media.peerconnection.enabled: false
        """.trimIndent() + "\n"
    }
}
