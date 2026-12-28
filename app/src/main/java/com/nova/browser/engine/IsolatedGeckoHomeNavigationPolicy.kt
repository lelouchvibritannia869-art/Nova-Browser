package com.nova.browser.engine

/** Allows only Nova's own generated local home document through protected-route destination checks. */
internal object IsolatedGeckoHomeNavigationPolicy {
    fun isGeneratedHome(savedHomePage: String, target: String, generatedHome: String): Boolean =
        (savedHomePage.isBlank() || savedHomePage == "nova://home" || savedHomePage == "about:home") &&
            target == generatedHome
}
