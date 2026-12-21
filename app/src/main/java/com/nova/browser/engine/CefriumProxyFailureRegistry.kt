package com.nova.browser.engine

import com.cefrium.CefriumBrowser

/** Routes Cefrium protected-proxy failures to the owning browser instance. */
internal object CefriumProxyFailureRegistry {
    private val callbacks = java.util.IdentityHashMap<CefriumBrowser, (Int, Boolean) -> Unit>()

    fun register(browser: CefriumBrowser, callback: (Int, Boolean) -> Unit) {
        synchronized(callbacks) { callbacks[browser] = callback }
    }

    fun unregister(browser: CefriumBrowser) {
        synchronized(callbacks) { callbacks.remove(browser) }
    }

    fun dispatch(browser: CefriumBrowser, error: Int, mainFrame: Boolean) {
        val callback = synchronized(callbacks) { callbacks[browser] }
        callback?.invoke(error, mainFrame)
    }
}
