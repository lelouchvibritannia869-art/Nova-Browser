package com.nova.browser.engine

import android.content.Intent
import android.view.View
import java.util.concurrent.atomic.AtomicBoolean

enum class EngineType { CEFRIUM, GECKO }

const val NOVA_QUICK_SETTINGS_URL = "nova://quick-settings"
enum class TabMode { NORMAL, PRIVATE, GUEST }

data class NavigationRecord(
    val url: String,
    val title: String,
    val engine: EngineType,
    val visitedAt: Long = System.currentTimeMillis()
)

data class FindInPageResult(val activeMatch: Int, val totalMatches: Int)

interface BrowserEngine {
    val view: View
    val type: EngineType
    /** The route actually configured for this engine instance. */
    val networkRoute: BrowserNetworkRoute get() = BrowserNetworkRoute.DIRECT
    /** Explicit feature support; callers must not infer support from engine type. */
    val capabilities: BrowserEngineCapabilities get() = BrowserEngineCapabilities(
        stopLoading = supportsStopLoading,
        desktopMode = supportsDesktopMode,
        findInPage = false,
        pageText = false,
        pageActions = false,
        downloads = false,
        sitePermissions = false
    )
    /** Immutable, engine-neutral snapshot; concrete engines publish native state changes. */
    val stateSnapshot: BrowserEngineState get() = BrowserEngineState(type, documentGeneration = documentGeneration)
    /** Subscribe to state changes. The returned handle removes only this observer. */
    fun observe(observer: BrowserEngineObserver): AutoCloseable = AutoCloseable { }
    /** Increments for each newly loaded document, including reloads of the same URL. */
    val documentGeneration: Long get() = 0L
    var onPageStarted: ((String) -> Unit)?
    var onPageFinished: ((String) -> Unit)?
        get() = null
        set(value) {}
    var onPageError: ((String?) -> Unit)?
    var onTitleChanged: ((String) -> Unit)?
    var onInternalNavigation: ((String) -> Boolean)?
        get() = null
        set(value) {}
    fun loadUrl(url: String)
    /** Updates the local Nova start page with Android validated-network state when supported. */
    fun updateNativeConnectivity(online: Boolean) {}
    fun goBack()
    fun goForward() {}
    fun reload()
    /** Stops the active document load when the engine exposes a native cancellation API. */
    fun stopLoading(): Boolean = false
    val supportsStopLoading: Boolean get() = false
    val supportsDesktopMode: Boolean get() = false
    /** Searches the active document. A null query with [isNewSearch] false repeats the previous query where supported. */
    fun findInPage(query: String?, forward: Boolean, isNewSearch: Boolean, callback: (FindInPageResult?) -> Unit) {
        callback(null)
    }
    fun clearFindInPage() {}
    fun findInPageCancellable(
        query: String?, forward: Boolean, isNewSearch: Boolean, callback: (FindInPageResult?) -> Unit
    ): BrowserEngineOperation {
        val cancelled = AtomicBoolean(false)
        findInPage(query, forward, isNewSearch) { result -> if (!cancelled.get()) callback(result) }
        return BrowserEngineOperation { cancelled.compareAndSet(false, true) }
    }
    /** Returns visible page text only after an explicit user request. */
    fun extractPageText(callback: (String?) -> Unit) { callback(null) }
    /** Suppresses late callback delivery after cancellation or tab disposal. */
    fun extractPageTextCancellable(callback: (String?) -> Unit): BrowserEngineOperation {
        val cancelled = AtomicBoolean(false)
        extractPageText { result -> if (!cancelled.get()) callback(result) }
        return BrowserEngineOperation { cancelled.compareAndSet(false, true) }
    }
    /** Agent-only page context may include safe field labels; normal summaries must not receive that metadata. */
    fun extractAgentPageContext(callback: (String?) -> Unit) { extractPageText(callback) }
    fun extractAgentPageContextCancellable(callback: (String?) -> Unit): BrowserEngineOperation {
        val cancelled = AtomicBoolean(false)
        extractAgentPageContext { result -> if (!cancelled.get()) callback(result) }
        return BrowserEngineOperation { cancelled.compareAndSet(false, true) }
    }
    /** Runs a fixed native allow-list action in the current HTTP(S) document. */
    fun performPageAction(action: BrowserPageAction, callback: (BrowserPageActionResult) -> Unit): () -> Unit {
        callback(BrowserPageActionResult(false, "Page actions are not available in this engine."))
        return {}
    }
    fun performPageActionCancellable(
        action: BrowserPageAction, callback: (BrowserPageActionResult) -> Unit
    ): BrowserEngineOperation {
        val cancelled = AtomicBoolean(false)
        val nativeCancel = performPageAction(action) { result -> if (!cancelled.get()) callback(result) }
        return BrowserEngineOperation {
            if (cancelled.compareAndSet(false, true)) { nativeCancel(); true } else false
        }
    }
    fun setActive(active: Boolean) {}
    fun setDesktopMode(enabled: Boolean) {}
    fun isMediaPlaying(): Boolean = false
    fun canSafelyHandoffCurrentPage(): Boolean = false
    fun onHostPause() {}
    fun onHostStop() { onHostPause() }
    fun onHostResume() {}
    fun onPictureInPictureModeChanged(enabled: Boolean) {}
    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean = false
    fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray): Boolean = false
    fun close()
}

