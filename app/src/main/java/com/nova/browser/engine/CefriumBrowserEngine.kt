package com.nova.browser.engine

import android.app.Activity
import android.content.Intent
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.ValueCallback
import com.cefrium.Cefrium
import com.cefrium.CefriumBrowser
import com.cefrium.CefriumDownloadClient
import com.cefrium.CefriumNavigationClient
import com.cefrium.CefriumSecureDnsMode
import com.nova.browser.data.BrowserSettingsRepository
import java.io.File
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

@Suppress("DEPRECATION")
class CefriumBrowserEngine(activity: Activity) : BrowserEngine {
    private val browser: CefriumBrowser
    override val view: View get() = browser.surfaceContainer
    override val type: EngineType = EngineType.CEFRIUM
    override var onPageStarted: ((String) -> Unit)? = null
    override var onPageError: ((String?) -> Unit)? = null
    override var onTitleChanged: ((String) -> Unit)? = null
    var onExternalDownloadCompleted: ((String, String, String) -> Unit)? = null
    var onDownloadFailed: ((String) -> Unit)? = null
    var onMediaPlaybackChanged: ((Boolean) -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())
    private var active = false
    private var inPictureInPicture = false
    private var closed = false
    @Volatile private var mediaPlaying = false
    @Volatile private var safeGetNavigation = true
    private val completedDownloadIds = ConcurrentHashMap.newKeySet<Int>()

    private val mediaPoll = object : Runnable {
        override fun run() {
            if (closed || (!active && !inPictureInPicture)) return
            runCatching {
                browser.evaluateJavaScript(MEDIA_PLAYING_SCRIPT, ValueCallback { result ->
                    val playing = result?.trim()?.trim('"') == "true"
                    if (playing != mediaPlaying) {
                        mediaPlaying = playing
                        onMediaPlaybackChanged?.invoke(playing)
                    }
                    if (!closed && (active || inPictureInPicture)) handler.postDelayed(this, MEDIA_POLL_MS)
                })
            }.onFailure {
                if (!closed && (active || inPictureInPicture)) handler.postDelayed(this, MEDIA_POLL_MS)
            }
        }
    }

    init {
        val settings = BrowserSettingsRepository(activity).read()
        val dnsMode = when {
            !settings.secureDnsEnabled -> CefriumSecureDnsMode.OFF
            settings.secureDnsStrict -> CefriumSecureDnsMode.SECURE
            else -> CefriumSecureDnsMode.AUTOMATIC
        }
        val dnsTemplate = if (settings.secureDnsEnabled && settings.secureDnsStrict) toDnsTemplate(settings.secureDnsUrl) else null
        if (!Cefrium.setSecureDns(dnsMode, dnsTemplate)) {
            android.util.Log.w(TAG, "Cefrium rejected the selected secure-DNS mode")
        }

        if (settings.trackingProtection) {
            runCatching {
                Cefrium.downloadAndLoadEasyList(activity.applicationContext)
                Cefrium.loadYouTubeAdRules()
            }.onFailure { android.util.Log.w(TAG, "Could not initialize Cefrium ad filters", it) }
        }

        browser = CefriumBrowser.createWithSurface(activity)
        browser.setAdBlockEnabled(settings.trackingProtection)
        browser.setJavaScriptEnabled(true)
        browser.setMediaSessionEnabled(true)
        installPrivacySignals(settings.globalPrivacyControl, settings.fingerprintingProtection)

        browser.setNavigationClient(object : CefriumNavigationClient {
            override fun onBeforeNavigate(browser: CefriumBrowser, request: com.cefrium.CefriumNavigationRequest): Boolean {
                safeGetNavigation = SafeEngineHandoffPolicy.nextIsSafe(
                    safeGetNavigation, request.method, request.isForMainFrame, request.isRedirect
                )
                return false
            }
            override fun onUrlChanged(browser: CefriumBrowser, url: String) {
                if (url.isNotBlank()) onPageStarted?.invoke(url)
            }
            override fun onLoadStart(browser: CefriumBrowser, url: String) {
                if (url.isNotBlank()) onPageStarted?.invoke(url)
            }
            override fun onLoadError(browser: CefriumBrowser, error: com.cefrium.CefriumLoadError) {
                onPageError?.invoke(browser.url)
            }
        })

        browser.setOnTitleChangedListener { title ->
            if (!title.isNullOrBlank()) onTitleChanged?.invoke(title)
        }

        browser.setDownloadClient(object : CefriumDownloadClient {
            override fun onBeforeDownload(
                browser: CefriumBrowser,
                item: CefriumBrowser.DownloadItem,
                callback: CefriumBrowser.BeforeDownloadCallback
            ) {
                val base = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: activity.filesDir
                val directory = File(base, "Nova").apply { mkdirs() }
                val suggested = item.suggestedName.orEmpty().ifBlank { "nova-download" }
                val safeName = suggested.replace(Regex("[^A-Za-z0-9._-]"), "_").take(110).ifBlank { "nova-download" }
                callback.allow(File(directory, "${System.currentTimeMillis()}_$safeName").absolutePath)
            }
            override fun onDownloadUpdated(browser: CefriumBrowser, item: CefriumBrowser.DownloadItem) {
                if (item.isComplete && completedDownloadIds.add(item.id)) {
                    val path = item.fullPath
                    if (!path.isNullOrBlank()) onExternalDownloadCompleted?.invoke(item.url.orEmpty(), item.suggestedName.orEmpty(), path)
                    else onDownloadFailed?.invoke(item.url.orEmpty())
                } else if (item.isInterrupted || item.isCanceled) onDownloadFailed?.invoke(item.url.orEmpty())
            }
        })
    }

    private fun installPrivacySignals(gpc: Boolean, fingerprinting: Boolean) {
        if (gpc) browser.addDocumentStartJavaScript(
            """
            (() => {
              try {
                Object.defineProperty(Navigator.prototype, 'globalPrivacyControl', { configurable: true, get: () => true });
                Object.defineProperty(Navigator.prototype, 'doNotTrack', { configurable: true, get: () => '1' });
              } catch (_) {}
            })();
            """.trimIndent(), setOf("*")
        )
        if (fingerprinting) browser.addDocumentStartJavaScript(
            """
            (() => {
              const define = (name, value) => {
                try { Object.defineProperty(Navigator.prototype, name, { configurable: true, get: () => value }); } catch (_) {}
              };
              define('hardwareConcurrency', Math.min(4, navigator.hardwareConcurrency || 4));
              if ('deviceMemory' in Navigator.prototype || 'deviceMemory' in navigator) define('deviceMemory', 4);
            })();
            """.trimIndent(), setOf("*")
        )
    }

    override fun loadUrl(url: String) { safeGetNavigation = true; browser.loadUrl(url) }
    override fun goBack() { safeGetNavigation = false; if (browser.canGoBack()) browser.goBack() }
    override fun goForward() { safeGetNavigation = false; if (browser.canGoForward()) browser.goForward() }
    override fun reload() { safeGetNavigation = false; browser.reload() }

    override fun canSafelyHandoffCurrentPage(): Boolean {
        if (!safeGetNavigation || browser.isClosed()) return false
        return runCatching {
            val uri = URI(browser.url.orEmpty())
            uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank()
        }.getOrDefault(false)
    }

    override fun setActive(active: Boolean) {
        this.active = active
        if (!browser.isClosed()) browser.setPageVisible(active || inPictureInPicture)
        if (active || inPictureInPicture) scheduleMediaPoll() else {
            handler.removeCallbacks(mediaPoll)
            if (mediaPlaying) { mediaPlaying = false; onMediaPlaybackChanged?.invoke(false) }
        }
    }

    override fun onPictureInPictureModeChanged(enabled: Boolean) {
        inPictureInPicture = enabled
        if (!browser.isClosed()) {
            browser.setPageVisible(true)
            if (enabled) scheduleMediaPoll()
            else if (active) browser.onResume() else browser.onPause()
        }
    }

    override fun setDesktopMode(enabled: Boolean) {
        if (!browser.isClosed()) browser.setUserAgentOverride(if (enabled) DESKTOP_USER_AGENT else null)
    }
    override fun isMediaPlaying(): Boolean = mediaPlaying || (!browser.isClosed() && browser.isPlayingAudio())
    override fun onHostPause() {
        if (!browser.isClosed() && !inPictureInPicture) { handler.removeCallbacks(mediaPoll); browser.onPause() }
    }
    override fun onHostResume() {
        if (!browser.isClosed()) { browser.onResume(); if (active || inPictureInPicture) scheduleMediaPoll() }
    }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean =
        browser.onActivityResult(requestCode, resultCode, data)

    @Suppress("UNCHECKED_CAST")
    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ): Boolean = browser.onRequestPermissionsResult(requestCode, permissions as Array<String>, grantResults)

    private fun scheduleMediaPoll() {
        if (!closed) { handler.removeCallbacks(mediaPoll); handler.post(mediaPoll) }
    }
    override fun close() {
        if (closed) return
        closed = true
        handler.removeCallbacksAndMessages(null)
        mediaPlaying = false
        onMediaPlaybackChanged?.invoke(false)
        if (!browser.isClosed()) browser.close()
    }

    private fun toDnsTemplate(endpoint: String): String {
        val value = endpoint.trim()
        return when {
            value.contains("{?dns}") || value.contains("{dns}") -> value
            value.contains("?") -> "$value&dns={dns}"
            else -> "$value{?dns}"
        }
    }

    private companion object {
        const val TAG = "NovaCefrium"
        const val MEDIA_POLL_MS = 900L
        const val MEDIA_PLAYING_SCRIPT =
            "Array.from(document.querySelectorAll('video,audio')).some(m => !m.paused && !m.ended && m.readyState >= 2)"
        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36"
    }
}
