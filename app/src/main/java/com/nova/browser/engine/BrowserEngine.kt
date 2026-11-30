package com.nova.browser.engine

import android.view.View

enum class EngineType { CEFRIUM, GECKO }
enum class TabMode { NORMAL, PRIVATE, GUEST }

data class NavigationRecord(
    val url: String,
    val title: String,
    val engine: EngineType,
    val visitedAt: Long = System.currentTimeMillis()
)

/** Engine-neutral contract. Cefrium is not enabled until its Android runtime is verified. */
interface BrowserEngine {
    val view: View
    val type: EngineType
    fun loadUrl(url: String)
    fun goBack()
    fun goForward()
    fun reload()
    fun onPictureInPictureModeChanged(enabled: Boolean) {}
    fun close()
}
