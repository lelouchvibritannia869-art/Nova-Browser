package com.nova.browser.engine

import android.content.Intent
import android.view.View

enum class EngineType { CEFRIUM, GECKO }
enum class TabMode { NORMAL, PRIVATE, GUEST }

data class NavigationRecord(
    val url: String,
    val title: String,
    val engine: EngineType,
    val visitedAt: Long = System.currentTimeMillis()
)

object EngineSelectionPolicy {
    fun preferredEngine(mode: TabMode): EngineType =
        if (mode == TabMode.NORMAL) EngineType.CEFRIUM else EngineType.GECKO
}

interface BrowserEngine {
    val view: View
    val type: EngineType
    var onPageStarted: ((String) -> Unit)?
    var onPageError: ((String?) -> Unit)?
    var onTitleChanged: ((String) -> Unit)?
    fun loadUrl(url: String)
    fun goBack()
    fun goForward() {}
    fun reload()
    fun setActive(active: Boolean) {}
    fun setDesktopMode(enabled: Boolean) {}
    fun isMediaPlaying(): Boolean = false
    fun onHostPause() {}
    fun onHostResume() {}
    fun onPictureInPictureModeChanged(enabled: Boolean) {}
    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean = false
    fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray): Boolean = false
    fun close()
}
