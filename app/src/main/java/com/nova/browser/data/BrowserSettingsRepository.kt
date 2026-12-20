package com.nova.browser.data

import android.content.Context

enum class HomePageTheme(val label: String) {
    KALI_DRAGON("Kali black dragon"), MIDNIGHT("Midnight"), LIGHT("Light");
    companion object {
        fun from(value: String?): HomePageTheme = when (value) {
            // Both legacy dark choices render the same homepage palette. Keep old
            // preferences readable while normalizing them to the sole dark option.
            MIDNIGHT.name -> KALI_DRAGON
            else -> entries.firstOrNull { it.name == value } ?: KALI_DRAGON
        }
    }
}

enum class SearchProvider(val label: String, val template: String) {
    GOOGLE("Google", "https://www.google.com/search?q="),
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q="),
    BING("Bing", "https://www.bing.com/search?q="),
    PERPLEXITY("Perplexity", "https://www.perplexity.ai/search?q=")
}

data class BrowserSettings(
    val homePage: String = "nova://home",
    val homePageTheme: HomePageTheme = HomePageTheme.KALI_DRAGON,
    val searchProvider: SearchProvider = SearchProvider.GOOGLE,
    val darkMode: Boolean = true,
    val dataSaver: Boolean = false,
    val trackingProtection: Boolean = true,
    val clearCookiesOnExit: Boolean = false,
    val secureDnsEnabled: Boolean = false,
    val secureDnsUrl: String = DEFAULT_SECURE_DNS_URL,
    val globalPrivacyControl: Boolean = true,
    val fingerprintingProtection: Boolean = false,
    val secureDnsStrict: Boolean = false,
    val oneVpnEnabled: Boolean = false,
    val firewallEnabled: Boolean = true,
    val compactTabSelectorEnabled: Boolean = false
)

const val DEFAULT_SECURE_DNS_URL = "https://cloudflare-dns.com/dns-query"

class BrowserSettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("nova_browser_settings", Context.MODE_PRIVATE)

    fun read() = synchronized(BROWSER_STATE_LOCK) { BrowserSettings(
        homePage = prefs.getString("homePage", "nova://home") ?: "nova://home",
        homePageTheme = HomePageTheme.from(prefs.getString("homePageTheme", HomePageTheme.KALI_DRAGON.name)),
        searchProvider = runCatching {
            SearchProvider.valueOf(prefs.getString("searchProvider", SearchProvider.GOOGLE.name)!!)
        }.getOrDefault(SearchProvider.GOOGLE),
        darkMode = prefs.getBoolean("darkMode", true),
        dataSaver = prefs.getBoolean("dataSaver", false),
        trackingProtection = prefs.getBoolean("trackingProtection", true),
        clearCookiesOnExit = prefs.getBoolean("clearCookiesOnExit", false),
        secureDnsEnabled = prefs.getBoolean("secureDnsEnabled", false),
        secureDnsUrl = prefs.getString("secureDnsUrl", DEFAULT_SECURE_DNS_URL)
            ?.takeIf { isValidSecureDnsUrl(it) } ?: DEFAULT_SECURE_DNS_URL,
        globalPrivacyControl = prefs.getBoolean("globalPrivacyControl", true),
        fingerprintingProtection = prefs.getBoolean("fingerprintingProtection", false),
        secureDnsStrict = prefs.getBoolean("secureDnsStrict", false),
        oneVpnEnabled = prefs.getBoolean("oneVpnEnabled", false),
        firewallEnabled = prefs.getBoolean("firewallEnabled", true),
        compactTabSelectorEnabled = prefs.getBoolean("compactTabSelectorEnabled", false)
    ) }

    private fun isValidSecureDnsUrl(value: String): Boolean = runCatching {
        java.net.URI(value).let { it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null }
    }.getOrDefault(false)

    fun update(transform: (BrowserSettings) -> BrowserSettings): BrowserSettings = synchronized(BROWSER_STATE_LOCK) {
        val next = transform(read())
        check(prefs.edit().putString("homePage", next.homePage)
            .putString("homePageTheme", next.homePageTheme.name)
            .putString("searchProvider", next.searchProvider.name)
            .putBoolean("darkMode", next.darkMode)
            .putBoolean("dataSaver", next.dataSaver)
            .putBoolean("trackingProtection", next.trackingProtection)
            .putBoolean("clearCookiesOnExit", next.clearCookiesOnExit)
            .putBoolean("secureDnsEnabled", next.secureDnsEnabled)
            .putString("secureDnsUrl", next.secureDnsUrl)
            .putBoolean("globalPrivacyControl", next.globalPrivacyControl)
            .putBoolean("fingerprintingProtection", next.fingerprintingProtection)
            .putBoolean("secureDnsStrict", next.secureDnsStrict)
            .putBoolean("oneVpnEnabled", next.oneVpnEnabled)
            .putBoolean("firewallEnabled", next.firewallEnabled)
            .putBoolean("compactTabSelectorEnabled", next.compactTabSelectorEnabled).commit()) { "Could not save Nova browser settings" }
        next
    }
}
