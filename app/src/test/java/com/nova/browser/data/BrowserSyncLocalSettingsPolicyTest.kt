package com.nova.browser.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserSyncLocalSettingsPolicyTest {
    @Test fun cloudSyncNeverChangesLocalVpnRoutePreference() {
        assertTrue(BrowserSyncLocalSettingsPolicy.preserveDevicePrivacy(
            BrowserSettings(oneVpnEnabled = true), BrowserSettings(oneVpnEnabled = false)
        ).oneVpnEnabled)
        assertFalse(BrowserSyncLocalSettingsPolicy.preserveDevicePrivacy(
            BrowserSettings(oneVpnEnabled = false), BrowserSettings(oneVpnEnabled = true)
        ).oneVpnEnabled)
        assertTrue(BrowserSyncLocalSettingsPolicy.preserveDevicePrivacy(
            BrowserSettings(firewallEnabled = true), BrowserSettings(firewallEnabled = false)
        ).firewallEnabled)
        assertFalse(BrowserSyncLocalSettingsPolicy.preserveDevicePrivacy(
            BrowserSettings(firewallEnabled = false), BrowserSettings(firewallEnabled = true)
        ).firewallEnabled)
    }

    @Test fun cloudSyncKeepsPrivacyAndDnsPreferencesLocalButSyncsAppearance() {
        val local = BrowserSettings(dataSaver = true, trackingProtection = false, secureDnsEnabled = true,
            secureDnsUrl = "https://dns.example/dns-query", globalPrivacyControl = false,
            fingerprintingProtection = true, secureDnsStrict = true, oneVpnEnabled = true,
            firewallEnabled = false, compactTabSelectorEnabled = true)
        val cloud = BrowserSettings(homePage = "https://example.com", darkMode = false,
            dataSaver = false, trackingProtection = true, secureDnsEnabled = false,
            globalPrivacyControl = true, fingerprintingProtection = false, secureDnsStrict = false)
        val merged = BrowserSyncLocalSettingsPolicy.preserveDevicePrivacy(local, cloud)
        assertEquals("https://example.com", merged.homePage)
        assertFalse(merged.darkMode)
        assertTrue(merged.dataSaver)
        assertFalse(merged.trackingProtection)
        assertTrue(merged.secureDnsEnabled)
        assertEquals(local.secureDnsUrl, merged.secureDnsUrl)
        assertFalse(merged.globalPrivacyControl)
        assertTrue(merged.fingerprintingProtection)
        assertTrue(merged.secureDnsStrict)
        assertTrue(merged.oneVpnEnabled)
        assertFalse(merged.firewallEnabled)
        assertTrue(merged.compactTabSelectorEnabled)
    }
}
