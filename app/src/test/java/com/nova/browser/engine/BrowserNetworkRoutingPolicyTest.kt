package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class BrowserNetworkRoutingPolicyTest {
    @Test
    fun torIsExclusiveToGuestMode() {
        val guest = BrowserNetworkRoutingPolicy.select(TabMode.GUEST, oneVpnEnabled = true, engineOverride = EngineType.GECKO)
        val normal = BrowserNetworkRoutingPolicy.select(TabMode.NORMAL, oneVpnEnabled = false)
        val private = BrowserNetworkRoutingPolicy.select(TabMode.PRIVATE, oneVpnEnabled = true, engineOverride = EngineType.CEFRIUM)

        assertEquals(BrowserNetworkPlan(EngineType.CEFRIUM, BrowserNetworkRoute.TOR), guest)
        assertEquals(BrowserNetworkRoute.DIRECT, normal.route)
        assertEquals(BrowserNetworkPlan(EngineType.GECKO, BrowserNetworkRoute.DIRECT), private)
    }

    @Test
    fun oneVpnForcesSupportedEngineForRegularTabsOnly() {
        val normal = BrowserNetworkRoutingPolicy.select(TabMode.NORMAL, oneVpnEnabled = true, engineOverride = EngineType.GECKO)
        val private = BrowserNetworkRoutingPolicy.select(TabMode.PRIVATE, oneVpnEnabled = true)

        assertEquals(BrowserNetworkPlan(EngineType.CEFRIUM, BrowserNetworkRoute.ONE_VPN), normal)
        assertEquals(BrowserNetworkRoute.DIRECT, private.route)
    }

    @Test
    fun manualEngineOverrideStillWorksWhenVpnIsOff() {
        val normal = BrowserNetworkRoutingPolicy.select(TabMode.NORMAL, oneVpnEnabled = false, engineOverride = EngineType.GECKO)
        assertEquals(BrowserNetworkPlan(EngineType.GECKO, BrowserNetworkRoute.DIRECT), normal)
    }
}
