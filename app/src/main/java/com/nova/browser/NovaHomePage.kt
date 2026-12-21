package com.nova.browser

import com.nova.browser.data.SearchProvider
import com.nova.browser.data.HomePageTheme
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** A self-contained Nova start page rendered locally by the active browser session. */
object NovaHomePage {
    private const val BEST_SCORE_PREFS = "nova_2048"
    private const val BEST_SCORE_KEY = "best_score"
    const val BEST_SCORE_TITLE_PREFIX = NovaHomePageRenderer.BEST_SCORE_TITLE_PREFIX

    fun bestScore(context: Context): Int = context.getSharedPreferences(BEST_SCORE_PREFS, Context.MODE_PRIVATE)
        .getInt(BEST_SCORE_KEY, 0).coerceAtLeast(0)

    fun saveBestScore(context: Context, score: Int) {
        if (score < 0) return
        val prefs = context.getSharedPreferences(BEST_SCORE_PREFS, Context.MODE_PRIVATE)
        if (score > prefs.getInt(BEST_SCORE_KEY, 0)) prefs.edit().putInt(BEST_SCORE_KEY, score).apply()
    }

    /** A connected Wi-Fi/mobile network without validated internet is still offline for the start page. */
    fun isOffline(context: Context): Boolean {
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val network = connectivity.activeNetwork ?: return true
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return true
        return !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
            !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun dataUri(
        provider: SearchProvider,
        theme: HomePageTheme = HomePageTheme.KALI_DRAGON,
        bestScore: Int = 0,
        offlineAtLoad: Boolean = false
    ): String = NovaHomePageRenderer.render(provider, theme, bestScore, offlineAtLoad)

}
