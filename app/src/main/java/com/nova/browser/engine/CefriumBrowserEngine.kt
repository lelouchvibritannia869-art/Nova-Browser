package com.nova.browser.engine

import android.app.Activity
import android.content.Intent
import android.view.View
import com.cefrium.CefriumBrowser

@Suppress("DEPRECATION")
class CefriumBrowserEngine(activity: Activity) : BrowserEngine {
    private val browser = CefriumBrowser.createWithSurface(activity)
    override val view: View = browser.surfaceContainer
    override val type: EngineType = EngineType.CEFRIUM
    override var onPageStarted: ((String) -> Unit)? = null
    override var onPageError: ((String?) -> Unit)? = null
    override var onTitleChanged: ((String) -> Unit)? = null

    init {
        browser.setOnUrlChangedListener { url ->
            if (!url.isNullOrBlank()) onPageStarted?.invoke(url)
        }
        browser.setOnTitleChangedListener { title ->
            if (!title.isNullOrBlank()) onTitleChanged?.invoke(title)
        }
    }

    override fun loadUrl(url: String) = browser.loadUrl(url)
    override fun goBack() { if (browser.canGoBack()) browser.goBack() }
    override fun goForward() { if (browser.canGoForward()) browser.goForward() }
    override fun reload() = browser.reload()
    override fun setActive(active: Boolean) {
        if (!browser.isClosed()) browser.setPageVisible(active)
    }
    override fun setDesktopMode(enabled: Boolean) {
        if (!browser.isClosed()) browser.setUserAgentOverride(if (enabled) DESKTOP_USER_AGENT else null)
    }
    override fun isMediaPlaying(): Boolean = !browser.isClosed() && browser.isPlayingAudio()
    override fun onHostPause() { if (!browser.isClosed()) browser.onPause() }
    override fun onHostResume() { if (!browser.isClosed()) browser.onResume() }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean =
        browser.onActivityResult(requestCode, resultCode, data)
    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ): Boolean = browser.onRequestPermissionsResult(requestCode, permissions.toTypedArray(), grantResults)
    override fun close() { if (!browser.isClosed()) browser.close() }

    private companion object {
        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/152.0.0.0 Safari/537.36"
    }
}
