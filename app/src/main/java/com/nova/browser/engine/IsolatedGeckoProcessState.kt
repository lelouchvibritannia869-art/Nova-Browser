package com.nova.browser.engine

/**
 * Process-wide bootstrap signal survives in-place Gecko Activity recreation.
 * This is deliberately not the verified Tor-ready signal: the controller must
 * still probe the active SOCKS route before publishing Guest Tor readiness.
 */
internal object IsolatedGeckoProcessState {
    @Volatile var torBootstrapped: Boolean = false
}
