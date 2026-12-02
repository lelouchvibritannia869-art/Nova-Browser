package com.nova.browser.engine

/** Process-wide Tor readiness survives in-place Gecko Activity configuration changes. */
internal object IsolatedGeckoProcessState {
    @Volatile var torReady: Boolean = false
}
