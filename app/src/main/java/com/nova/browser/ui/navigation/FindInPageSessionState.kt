package com.nova.browser.ui.navigation

/** Validates that an asynchronous find result still belongs to the same page, engine, and tab. */
internal class FindInPageSessionGuard(
    private val currentPageGeneration: () -> Long,
    private val isCurrentEngine: () -> Boolean,
    private val isActiveTab: () -> Boolean
) {
    fun isCurrent(expectedPageGeneration: Long): Boolean =
        expectedPageGeneration == currentPageGeneration() && isCurrentEngine() && isActiveTab()
}

/** Tracks the active dialog's page-change callback and prevents an old dialog clearing a newer one. */
internal class FindInPageInvalidationRegistry {
    private var currentCallback: (() -> Unit)? = null

    fun register(callback: (() -> Unit)?) {
        currentCallback = callback
    }

    fun clearIfCurrent(callback: () -> Unit) {
        if (currentCallback === callback) currentCallback = null
    }

    fun invalidate() {
        currentCallback?.invoke()
    }
}
