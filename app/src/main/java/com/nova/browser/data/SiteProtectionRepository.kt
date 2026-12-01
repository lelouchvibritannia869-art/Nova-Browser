package com.nova.browser.data

import android.content.Context
import java.net.IDN

/** Per-host privacy overrides. Missing entries inherit the user's global defaults. */
data class SiteProtectionSettings(
    val javascriptEnabled: Boolean,
    val trackingProtectionEnabled: Boolean
)

class SiteProtectionRepository(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("nova_site_protection", Context.MODE_PRIVATE)

    fun read(host: String, defaultTrackingProtection: Boolean, defaultJavascriptEnabled: Boolean): SiteProtectionSettings {
        val key = normalizedHost(host) ?: return SiteProtectionSettings(defaultJavascriptEnabled, defaultTrackingProtection)
        return SiteProtectionSettings(
            javascriptEnabled = prefs.getBoolean("$key.javascript", defaultJavascriptEnabled),
            trackingProtectionEnabled = prefs.getBoolean("$key.trackers", defaultTrackingProtection)
        )
    }

    fun save(host: String, javascriptEnabled: Boolean, trackingProtectionEnabled: Boolean): Boolean {
        val key = normalizedHost(host) ?: return false
        return prefs.edit().putBoolean("$key.javascript", javascriptEnabled)
            .putBoolean("$key.trackers", trackingProtectionEnabled).commit()
    }

    private fun normalizedHost(value: String): String? = runCatching {
        val host = IDN.toASCII(value.trim().trim('[', ']').trimEnd('.')).lowercase()
        host.takeIf { it.isNotBlank() && it.length <= 253 && !it.contains('/') && !it.contains(':') }
    }.getOrNull()
}
