package com.nova.browser.engine
internal object GeckoTorRuntimeConfig {
    fun yaml(port: Int): String {
        require(port in 1..65535)
        return """
            prefs:
              network.proxy.type.int: 1
              network.proxy.socks.string: "127.0.0.1"
              network.proxy.socks_port.int: $port
              network.proxy.socks_version.int: 5
              network.proxy.socks_remote_dns.boolean: true
              network.proxy.no_proxies_on.string: ""
              network.proxy.failover_direct.boolean: false
              network.trr.mode.int: 5
              network.dns.disablePrefetch.boolean: true
              network.prefetch-next.boolean: false
              network.http.speculative-parallel-limit.int: 0
              network.http.http3.enable.boolean: false
              media.peerconnection.enabled.boolean: false
              privacy.resistFingerprinting.boolean: true
              privacy.firstparty.isolate.boolean: true
        """.trimIndent() + "\n"
    }
    fun oneVpnYaml(port: Int): String {
        require(port in 1..65535)
        return """
            prefs:
              network.proxy.type.int: 1
              network.proxy.socks.string: "127.0.0.1"
              network.proxy.socks_port.int: $port
              network.proxy.socks_version.int: 5
              network.proxy.socks_remote_dns.boolean: true
              network.proxy.no_proxies_on.string: ""
              network.proxy.failover_direct.boolean: false
              network.trr.mode.int: 5
              network.dns.disablePrefetch.boolean: true
              network.prefetch-next.boolean: false
              network.http.speculative-parallel-limit.int: 0
              network.http.http3.enable.boolean: false
              media.peerconnection.enabled.boolean: false
        """.trimIndent() + "\n"
    }

}
