package com.nova.browser.ai

import com.nova.browser.engine.TabMode
import java.net.InetSocketAddress
import java.net.Proxy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProviderRequestPolicyTest {
    @Test fun guestRequiresAnExplicitTorProxyAndOriginalActiveEngine() {
        assertFalse(AiProviderRequestPolicy.canSend(TabMode.GUEST, true, true))
        assertTrue(AiProviderRequestPolicy.canSend(TabMode.GUEST, true, true, hasTorProxy = true))
        assertFalse(AiProviderRequestPolicy.canSend(TabMode.GUEST, false, true, hasTorProxy = true))
        assertFalse(AiProviderRequestPolicy.canSend(TabMode.GUEST, true, false, hasTorProxy = true))
    }
    @Test fun normalAndPrivateRequestsNeedTheOriginalActiveEngine() {
        assertTrue(AiProviderRequestPolicy.canSend(TabMode.NORMAL, true, true))
        assertTrue(AiProviderRequestPolicy.canSend(TabMode.PRIVATE, true, true))
        assertFalse(AiProviderRequestPolicy.canSend(TabMode.NORMAL, false, true))
        assertFalse(AiProviderRequestPolicy.canSend(TabMode.NORMAL, true, false))
        assertFalse(AiProviderRequestPolicy.canSend(TabMode.PRIVATE, false, true))
        assertFalse(AiProviderRequestPolicy.canSend(TabMode.PRIVATE, true, false))
    }

    @Test fun onlyLocalSocksProxiesQualifyAsGuestTorRoutes() {
        assertTrue(AiProviderRequestPolicy.isLocalTorSocksProxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", 9050))))
        assertFalse(AiProviderRequestPolicy.isLocalTorSocksProxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 9050))))
        assertFalse(AiProviderRequestPolicy.isLocalTorSocksProxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("proxy.example", 9050))))
    }
}
