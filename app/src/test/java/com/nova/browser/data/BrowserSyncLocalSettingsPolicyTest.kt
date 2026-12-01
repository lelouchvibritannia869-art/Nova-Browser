package com.nova.browser.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserSyncLocalSettingsPolicyTest {
    @Test
    fun cloudSyncNeverChangesLocalVpnRoutePreference() {
        assertTrue(BrowserSyncLocalSettingsPolicy.oneVpnEnabled(localValue = true))
        assertFalse(BrowserSyncLocalSettingsPolicy.oneVpnEnabled(localValue = false))
    }
}
