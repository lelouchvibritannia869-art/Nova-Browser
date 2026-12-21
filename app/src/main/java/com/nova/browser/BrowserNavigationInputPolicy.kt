package com.nova.browser

/** Converts NovaCore's search sentinel into the selected provider URL. */
internal object BrowserNavigationInputPolicy {
    fun searchTarget(resolved: String, searchTemplate: String): String =
        if (resolved.startsWith("SEARCH:")) {
            searchTemplate + java.net.URLEncoder.encode(resolved.removePrefix("SEARCH:"), "UTF-8")
        } else resolved
}
