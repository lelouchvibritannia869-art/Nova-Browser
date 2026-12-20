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
    private val isSessionAvailable: () -> Boolean,
    private val isNavigationAllowed: (String) -> Boolean = { true },
    private val documentGenerationProvider: () -> Long = { 0L }
) : BrowserEngine {
    init {
        require(mode == TabMode.PRIVATE || mode == TabMode.GUEST) {
            "The isolated Gecko adapter is only for Private and Guest modes."
        }
    }

    override val type: EngineType = EngineType.GECKO
    override val supportsStopLoading: Boolean get() = true
    override val supportsDesktopMode: Boolean get() = true
    override val documentGeneration: Long get() = runCatching(documentGenerationProvider).getOrDefault(0L)
    override var onPageStarted: ((String) -> Unit)? = null
    override var onPageFinished: ((String) -> Unit)? = null
    override var onPageError: ((String?) -> Unit)? = null
    override var onTitleChanged: ((String) -> Unit)? = null
    override var onInternalNavigation: ((String) -> Boolean)? = null

    override fun loadUrl(url: String) {
        check(isSessionAvailable()) { "The isolated Gecko session or its protected route is unavailable." }
        check(isSafeHttpUrl(url)) { "Isolated agent navigation is limited to valid HTTP(S) addresses." }
        check(runCatching { isNavigationAllowed(url) }.getOrDefault(false)) {
            "This destination is blocked by the current isolated network route."
        }
        session.loadUri(url)
    }

    override fun goBack() {
        check(isSessionAvailable()) { "The isolated Gecko session or its protected route is unavailable." }
        session.goBack()
    }

    override fun goForward() {
        check(isSessionAvailable()) { "The isolated Gecko session or its protected route is unavailable." }
        session.goForward()
    }

    override fun reload() {
        check(isSessionAvailable()) { "The isolated Gecko session or its protected route is unavailable." }
        session.reload()
    }

    override fun findInPage(query: String?, forward: Boolean, isNewSearch: Boolean, callback: (FindInPageResult?) -> Unit) {
        if (!isSessionAvailable()) { callback(null); return }
        val text = query?.trim().orEmpty()
        if (isNewSearch && text.isEmpty()) { callback(null); return }
        val flags = if (forward) GeckoSession.FINDER_FIND_FORWARD else GeckoSession.FINDER_FIND_BACKWARDS
        runCatching {
            session.finder.apply {
                displayFlags = GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL
                find(if (isNewSearch) text else null, flags).accept(
                    { result -> callback(result?.let { FindInPageResult(it.current, it.total) }) },
                    { callback(null) }
                )
            }
        }.onFailure { callback(null) }
    }

    override fun clearFindInPage() {
        if (isSessionAvailable()) runCatching { session.finder.clear() }
    }

    override fun stopLoading(): Boolean = isSessionAvailable() && runCatching { session.stop(); true }.getOrDefault(false)

    override fun setDesktopMode(enabled: Boolean) {
        check(isSessionAvailable()) { "The isolated Gecko session or protected route is unavailable." }
        session.settings.setUserAgentMode(if (enabled) org.mozilla.geckoview.GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else org.mozilla.geckoview.GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
        session.settings.setViewportMode(if (enabled) org.mozilla.geckoview.GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else org.mozilla.geckoview.GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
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

    override fun extractAgentPageContext(callback: (String?) -> Unit) {
        val url = currentUrl()
        val requestedGeneration = documentGeneration
        if (!isSessionAvailable() || !isSafeHttpUrl(url)) { callback(null); return }
        GeckoPageReaderBridge.requestAgentPageContext(
            runtime, session, url, ownerId,
            isStillCurrent = { isSessionAvailable() && currentUrl() == url && documentGeneration == requestedGeneration },
            callback = callback
        )
    }

    override fun performPageAction(
        action: BrowserPageAction,
        callback: (BrowserPageActionResult) -> Unit
    ): () -> Unit {
        val normalizedAction = action.normalized()
        val validation = BrowserPageActionValidator.validate(normalizedAction)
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
            action = normalizedAction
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
