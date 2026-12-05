package com.nova.browser.engine

import android.view.View
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession

/**
 * A non-owning BrowserEngine facade for the one isolated GeckoSession owned by
 * IsolatedGeckoActivity. close() deliberately does not close the Activity's session.
 */
class IsolatedGeckoAgentEngineAdapter(
    override val view: View,
    private val runtime: GeckoRuntime,
    private val session: GeckoSession,
    private val ownerId: String,
    private val mode: TabMode,
    private val currentUrl: () -> String,
    private val isSessionAvailable: () -> Boolean
) : BrowserEngine {
    init {
        require(mode == TabMode.PRIVATE || mode == TabMode.GUEST) {
            "The isolated Gecko adapter is only for Private and Guest modes."
        }
    }

    override val type: EngineType = EngineType.GECKO
    override var onPageStarted: ((String) -> Unit)? = null
    override var onPageError: ((String?) -> Unit)? = null
    override var onTitleChanged: ((String) -> Unit)? = null
    override var onInternalNavigation: ((String) -> Boolean)? = null

    override fun loadUrl(url: String) {
        check(isSessionAvailable()) { "The isolated Gecko session or its protected route is unavailable." }
        check(isSafeHttpUrl(url)) { "Isolated agent navigation is limited to valid HTTP(S) addresses." }
        session.loadUri(url)
    }

    override fun goBack() {
        check(isSessionAvailable()) { "The isolated Gecko session or its protected route is unavailable." }
        if (session.canGoBack()) session.goBack()
    }

    override fun goForward() {
        check(isSessionAvailable()) { "The isolated Gecko session or its protected route is unavailable." }
        if (session.canGoForward()) session.goForward()
    }

    override fun reload() {
        check(isSessionAvailable()) { "The isolated Gecko session or its protected route is unavailable." }
        session.reload()
    }

    override fun extractPageText(callback: (String?) -> Unit) {
        val url = currentUrl()
        if (!isSessionAvailable() || !isSafeHttpUrl(url)) {
            callback(null)
            return
        }
        GeckoPageReaderBridge.request(
            runtime, session, url, ownerId,
            isStillCurrent = { isSessionAvailable() && currentUrl() == url },
            callback = callback
        )
    }

    override fun performPageAction(
        action: BrowserPageAction,
        callback: (BrowserPageActionResult) -> Unit
    ): () -> Unit {
        val validation = BrowserPageActionValidator.validate(action)
        if (validation != null) {
            callback(BrowserPageActionResult(false, validation))
            return {}
        }
        val url = currentUrl()
        if (!isSessionAvailable() || !isSafeHttpUrl(url)) {
            callback(BrowserPageActionResult(false, "The isolated page or protected route is unavailable."))
            return {}
        }
        return GeckoPageReaderBridge.requestAgentAction(
            runtime, session, url, ownerId,
            isStillCurrent = { isSessionAvailable() && currentUrl() == url },
            action = action
        ) { raw -> callback(BrowserPageActionScripts.parseResult(raw)) }
    }

    override fun setActive(active: Boolean) {
        if (isSessionAvailable()) session.setActive(active)
    }

    override fun close() {
        // The isolated Activity owns and closes the GeckoSession. This adapter never does.
    }

    private fun isSafeHttpUrl(value: String): Boolean = runCatching {
        val uri = java.net.URI(value)
        uri.scheme?.lowercase() in setOf("http", "https") &&
            !uri.host.isNullOrBlank() && uri.rawUserInfo == null
    }.getOrDefault(false)
}
