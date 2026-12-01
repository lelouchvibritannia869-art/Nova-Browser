package com.nova.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OneVpnProxyProviderTest {
    @Test fun closingOneEngineKeepsAnotherEnginesHostTrusted() {
        OneVpnProxyProvider.setActiveProfileHost("engine-a", "node-a.example")
        val generationB = OneVpnProxyProvider.setActiveProfileHost("engine-b", "node-b.example")
        try {
            assertTrue(OneVpnProxyProvider.isKnownHost("node-a.example"))
            assertTrue(OneVpnProxyProvider.isKnownHost("node-b.example"))
            assertTrue(OneVpnProxyProvider.clearActiveProfileHost("engine-b", generationB))
            assertTrue(OneVpnProxyProvider.isKnownHost("node-a.example"))
            assertFalse(OneVpnProxyProvider.isKnownHost("node-b.example"))
        } finally {
            OneVpnProxyProvider.clearActiveProfileHost("engine-a")
            OneVpnProxyProvider.clearActiveProfileHost("engine-b")
        }
    }

    @Test fun changingOneEngineHostDoesNotRevokeAnotherEnginesHost() {
        val generationA = OneVpnProxyProvider.setActiveProfileHost("engine-a", "node-a.example")
        OneVpnProxyProvider.setActiveProfileHost("engine-b", "node-b.example")
        try {
            val updated = OneVpnProxyProvider.updateActiveProfileHost("engine-a", "node-a.example", "node-c.example", generationA) { true }
            assertNotNull(updated)
            assertTrue(OneVpnProxyProvider.isKnownHost("node-b.example"))
            assertTrue(OneVpnProxyProvider.isKnownHost("node-c.example"))
            assertFalse(OneVpnProxyProvider.isKnownHost("node-a.example"))
        } finally {
            OneVpnProxyProvider.clearActiveProfileHost("engine-a")
            OneVpnProxyProvider.clearActiveProfileHost("engine-b")
        }
    }
}
