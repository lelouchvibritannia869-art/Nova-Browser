package com.nova.browser.engine

import android.content.Intent
import android.view.View

enum class EngineType { CEFRIUM, GECKO }

const val NOVA_QUICK_SETTINGS_URL = "nova://quick-settings"
enum class TabMode { NORMAL, PRIVATE, GUEST }

object PictureInPicturePolicy {
    fun canEnter(mode: TabMode?, mediaPlaying: Boolean): Boolean =
        mode == TabMode.NORMAL && mediaPlaying
}

data class NavigationRecord(
    val url: String,
    val title: String,
    val engine: EngineType,
    val visitedAt: Long = System.currentTimeMillis()
)

data class FindInPageResult(val activeMatch: Int, val totalMatches: Int)

object EngineSelectionPolicy {
    fun preferredEngine(mode: TabMode): EngineType =
        if (mode == TabMode.NORMAL) EngineType.CEFRIUM else EngineType.GECKO
}

interface BrowserEngine {
    val view: View
    val type: EngineType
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
    /** Returns visible page text only after an explicit user request. */
    fun extractPageText(callback: (String?) -> Unit) { callback(null) }
    /** Agent-only page context may include safe field labels; normal summaries must not receive that metadata. */
    fun extractAgentPageContext(callback: (String?) -> Unit) { extractPageText(callback) }
    /** Runs a fixed native allow-list action in the current HTTP(S) document. */
    fun performPageAction(action: BrowserPageAction, callback: (BrowserPageActionResult) -> Unit): () -> Unit {
        callback(BrowserPageActionResult(false, "Page actions are not available in this engine."))
        return {}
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

object SafeEngineHandoffPolicy {
    fun nextIsSafe(previousWasGet: Boolean, method: String, isMainFrame: Boolean, isRedirect: Boolean): Boolean {
        if (!isMainFrame) return previousWasGet
        val get = method.equals("GET", true)
        return if (isRedirect) previousWasGet && get else get
    }
}
