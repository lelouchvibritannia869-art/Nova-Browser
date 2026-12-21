package com.nova.browser.engine

/** Ephemeral tabs retain their browser storage until the tab itself is closed. */
internal object BrowserEngineEvictionPolicy {
    fun canEvict(mode: TabMode?, isActive: Boolean): Boolean =
        !isActive && mode == TabMode.NORMAL
}
