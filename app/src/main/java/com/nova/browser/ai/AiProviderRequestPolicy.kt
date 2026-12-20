package com.nova.browser.ai

import com.nova.browser.engine.TabMode
import java.net.InetSocketAddress
import java.net.Proxy

/** Guest provider traffic is permitted only when the caller supplies its verified Tor SOCKS route. */
internal object AiProviderRequestPolicy {
    fun isLocalTorSocksProxy(proxy: Proxy?): Boolean {
        if (proxy?.type() != Proxy.Type.SOCKS) return false
        val address = proxy.address() as? InetSocketAddress ?: return false
        return address.port in 1..65_535 && address.address?.isLoopbackAddress == true
    }

    fun canSend(mode: TabMode, isActiveTab: Boolean, isSameEngine: Boolean, hasTorProxy: Boolean = false): Boolean =
        isActiveTab && isSameEngine && (mode != TabMode.GUEST || hasTorProxy)
}
