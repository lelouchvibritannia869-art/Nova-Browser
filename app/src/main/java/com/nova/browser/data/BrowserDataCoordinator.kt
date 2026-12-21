package com.nova.browser.data

/** Coordinates process-wide browser-state access across repository and sync operations. */
internal object BrowserDataCoordinator {
    val stateLock: Any = Any()
}

/** Kept as the shared lock symbol so existing repository contracts remain unchanged. */
internal val BROWSER_STATE_LOCK: Any = BrowserDataCoordinator.stateLock
