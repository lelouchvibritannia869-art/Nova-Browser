package com.nova.browser.engine

import android.app.Activity
import android.content.Intent
import android.view.View
import com.cefrium.Cefrium
import com.cefrium.CefriumBrowser
import com.cefrium.CefriumSecureDnsMode
import com.nova.browser.data.BrowserSettingsRepository

@Suppress("DEPRECATION")
class CefriumBrowserEngine(activity: Activity) : BrowserEngine {
    private val browser: CefriumBrowser
    override val view: View
        get() = browser.surfaceContainer
    override val type: EngineType = EngineType.CEFRIUM
    override var onPageStarted: ((String) -> Unit)? = null
    override var onPageError: ((String?) -> Unit)? = null
    override var onTitleChanged: ((String) -> Unit)? = null
    private var inPictureInPicture = false

    init {
        // Apply Nova's configured resolver before the first Chromium browser is created.
        // Cefrium's SECURE mode is fail-closed; GeckoView retains its own DoH-first fallback.
        val settings = BrowserSettingsRepository(activity).read()
        val dnsMode = if (settings.secureDnsEnabled) CefriumSecureDnsMode.SECURE else CefriumSecureDnsMode.OFF
        val dnsTemplate = if (settings.secureDnsEnabled) toDnsTemplate(settings.secureDnsUrl) else null
        if (!Cefrium.setSecureDns(dnsMode, dnsTemplate)) {
            android.util.Log.w("NovaCefrium", "Cefrium rejected the configured secure-DNS template")
        }
        browser = CefriumBrowser.createWithSurface(activity)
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
        if (!browser.isClosed()) browser.setPageVisible(active || inPictureInPicture)
    }

    override fun onPictureInPictureModeChanged(enabled: Boolean) {
        inPictureInPicture = enabled
        if (!browser.isClosed()) {
            browser.setPageVisible(true)
            if (!enabled) browser.onPause()
        }
    }
    override fun setDesktopMode(enabled: Boolean) {
        if (!browser.isClosed()) browser.setUserAgentOverride(if (enabled) DESKTOP_USER_AGENT else null)
    }
    override fun isMediaPlaying(): Boolean = !browser.isClosed() && browser.isPlayingAudio()
    override fun onHostPause() {
        if (!browser.isClosed() && !inPictureInPicture) browser.onPause()
    }
    override fun onHostResume() { if (!browser.isClosed()) browser.onResume() }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean =
        browser.onActivityResult(requestCode, resultCode, data)
    @Suppress("UNCHECKED_CAST")
    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ): Boolean = browser.onRequestPermissionsResult(requestCode, permissions as Array<String>, grantResults)
    override fun close() { if (!browser.isClosed()) browser.close() }

    private fun toDnsTemplate(endpoint: String): String {
        val value = endpoint.trim()
        return when {
            value.contains("{?dns}") || value.contains("{dns}") -> value
            value.contains("?") -> "$value&dns={dns}"
            else -> "$value{?dns}"
        }
    }

    private companion object {
        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/152.0.0.0 Safari/537.36"
    }
}
