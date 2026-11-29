package com.nova.browser.data

import android.content.Context

enum class SearchProvider(val label: String, val template: String) {
    GOOGLE("Google", "https://www.google.com/search?q="),
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q="),
    BING("Bing", "https://www.bing.com/search?q="),
    PERPLEXITY("Perplexity", "https://www.perplexity.ai/search?q=")
}

data class BrowserSettings(
    val homePage: String = "https://www.google.com",
    val searchProvider: SearchProvider = SearchProvider.GOOGLE,
    val darkMode: Boolean = true,
    val dataSaver: Boolean = false,
    val trackingProtection: Boolean = true,
    val clearCookiesOnExit: Boolean = false
)

class BrowserSettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("nova_browser_settings", Context.MODE_PRIVATE)

    fun read() = BrowserSettings(
        homePage = prefs.getString("homePage", "https://www.google.com") ?: "https://www.google.com",
        searchProvider = runCatching {
            SearchProvider.valueOf(prefs.getString("searchProvider", SearchProvider.GOOGLE.name)!!)
        }.getOrDefault(SearchProvider.GOOGLE),
        darkMode = prefs.getBoolean("darkMode", true),
        dataSaver = prefs.getBoolean("dataSaver", false),
        trackingProtection = prefs.getBoolean("trackingProtection", true),
        clearCookiesOnExit = prefs.getBoolean("clearCookiesOnExit", false)
    )

    fun update(transform: (BrowserSettings) -> BrowserSettings): BrowserSettings {
        val next = transform(read())
        prefs.edit().putString("homePage", next.homePage)
            .putString("searchProvider", next.searchProvider.name)
            .putBoolean("darkMode", next.darkMode)
            .putBoolean("dataSaver", next.dataSaver)
            .putBoolean("trackingProtection", next.trackingProtection)
            .putBoolean("clearCookiesOnExit", next.clearCookiesOnExit).apply()
        return next
    }
}
