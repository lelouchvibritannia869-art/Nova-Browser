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

    override fun loadUrl(url: String) {
        if (offlineSnapshotId != null) {
            offlineSnapshotId = null
            browser.setAdBlockEnabled(BrowserSettingsRepository(browserContext).read().trackingProtection)
        }
        safeGetNavigation = true
        currentPageUrl = url.substringBefore('#')
        currentPageBytes.set(0L)
        currentPageBlockedRequests.set(0)
        browser.loadUrl(url)
    }

    fun saveCurrentPageOffline(title: String) {
        val url = browser.url.orEmpty()
        if (!isHttpUrl(url)) {
            onOfflineCaptureFinished?.invoke(null, "Only HTTP(S) pages can be saved offline")
            return
        }
        if (!safeGetNavigation) {
            onOfflineCaptureFinished?.invoke(null, "This page was reached through a navigation that may have used POST. Open its address again before saving offline.")
            return
        }
        if (captureState != null) {
            onOfflineCaptureFinished?.invoke(null, "An offline save is already running")
            return
        }
        captureState = CaptureState(url.substringBefore('#'), title.ifBlank { url })
        browser.reload()
    }

    fun openOfflineSnapshot(snapshotId: String): Boolean {
        val record = offlineSnapshots.find(snapshotId) ?: return false
        if (!offlineSnapshots.verifySnapshot(snapshotId)) return false
        offlineSnapshotId = snapshotId
        browser.setAdBlockEnabled(false)
        browser.loadUrl(record.originalUrl)
        return true
    }

    fun exitOfflineMode(): Boolean {
        if (offlineSnapshotId == null) return false
        offlineSnapshotId = null
        browser.setAdBlockEnabled(BrowserSettingsRepository(browserContext).read().trackingProtection)
        browser.reload()
        return true
    }

    fun isOfflineMode(): Boolean = offlineSnapshotId != null
    fun offlinePageList(): List<OfflineSnapshotRecord> = offlineSnapshots.all()
    fun removeOfflinePage(snapshotId: String): Boolean {
        if (offlineSnapshotId == snapshotId) return false
        return offlineSnapshots.remove(snapshotId)
    }
    fun pageDataUsage(): Pair<Long, Int> = currentPageBytes.get() to currentPageBlockedRequests.get()

    private fun scheduleCaptureFinish() {
        if (captureState != null) {
            handler.removeCallbacks(finishCaptureRunnable)
            handler.postDelayed(finishCaptureRunnable, CAPTURE_SETTLE_MS)
        }
    }

    private val finishCaptureRunnable = Runnable { finishOfflineCapture() }

    private fun finishOfflineCapture() {
        val state = captureState ?: return
        captureState = null
        if (!state.mainFrameSucceeded || state.overflow || state.resources[state.targetUrl] == null) {
            val reason = when {
                state.overflow -> "The page exceeded the offline capture limits (24 MB or 512 resources)"
                !state.mainFrameSucceeded -> "The page did not finish loading successfully"
                else -> "The main page response was not captured; try reloading and saving again"
            }
            onOfflineCaptureFinished?.invoke(null, reason)
            return
        }
        val complete = state.failedResources.get() == 0 && state.blockedResources.get() == 0
        val record = offlineSnapshots.saveSnapshot(state.targetUrl, state.title, state.resources.values.toList(), complete)
        onOfflineCaptureFinished?.invoke(record, if (record == null) "The offline archive could not be verified or saved" else null)
    }
    override fun extractPageText(callback: (String?) -> Unit) {
        if (closed) { callback(null); return }
        val script = "JSON.stringify({title:document.title||'',text:(document.body&&document.body.innerText||'').slice(0,14000)})"
        runCatching {
            browser.evaluateJavaScript(script, ValueCallback { raw ->
                val decoded = runCatching { JSONTokener(raw.orEmpty()).nextValue() }.getOrNull()
                val payload = when (decoded) {
                    is JSONObject -> decoded
                    is String -> runCatching { JSONObject(decoded) }.getOrNull()
                    else -> null
                }
                val title = payload?.optString("title").orEmpty()
                val text = payload?.optString("text").orEmpty()
                callback(listOf(title, text).filter { it.isNotBlank() }.joinToString("\n\n").take(16_000).ifBlank { null })
            })
        }.onFailure { callback(null) }
    }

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
            if (enabled) browser.onResume()
            browser.setPageVisible(active || enabled)
            if (enabled) scheduleMediaPoll()
            else {
                if (active) browser.onResume() else browser.onPause()
                if (!active) handler.removeCallbacks(mediaPoll)
            }
        }
    }

    override fun setDesktopMode(enabled: Boolean) {
        if (!browser.isClosed()) browser.setUserAgentOverride(if (enabled) DESKTOP_USER_AGENT else null)
    }
    override fun isMediaPlaying(): Boolean = mediaPlaying || (!browser.isClosed() && browser.isPlayingAudio())
    override fun onHostPause() {
        if (!browser.isClosed() && !inPictureInPicture) { handler.removeCallbacks(mediaPoll); browser.onPause() }
    }
    override fun onHostStop() {
        if (!browser.isClosed()) {
            handler.removeCallbacks(mediaPoll)
            browser.onPause()
        }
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
        handler.removeCallbacks(finishCaptureRunnable)
        captureState = null
        resourceOwners.clear()
        if (closed) return
        handler.removeCallbacksAndMessages(null)
        mediaPlaying = false
        runCatching { onMediaPlaybackChanged?.invoke(false) }
        // Keep the proxy owner and error callback registered if native close fails;
        // MainActivity keeps the tab alive and may retry closing it.
        if (!browser.isClosed()) browser.close()
        if (networkRoute == BrowserNetworkRoute.ONE_VPN) {
            OneVpnProxyProvider.clearActiveProfileHost(vpnEngineId, activeVpnGeneration)
        }
        if (networkRoute != BrowserNetworkRoute.DIRECT) unregisterProxyErrorCallback()
        closed = true
    }

    private fun mimeTypeForUrl(url: String, isMainFrame: Boolean): String {
        if (isMainFrame) return "text/html"
        val path = url.substringBefore('?').substringBefore('#')
        val extension = path.substringAfterLast('.', "").lowercase()
        return when (extension) {
            "css" -> "text/css"
            "js", "mjs" -> "application/javascript"
            "json", "map" -> "application/json"
            "svg" -> "image/svg+xml"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            "ttf" -> "font/ttf"
            "otf" -> "font/otf"
            "wasm" -> "application/wasm"
            "html", "htm" -> "text/html"
            else -> URLConnection.guessContentTypeFromName(path) ?: "application/octet-stream"
        }
    }

    private fun isLoopbackUrl(value: String): Boolean = runCatching {
        val host = URI(value).host?.lowercase(java.util.Locale.ROOT)?.removePrefix("[")?.removeSuffix("]") ?: return@runCatching false
        host == "localhost" || host.endsWith(".localhost") || host == "::1" || host == "0.0.0.0" ||
            host.split('.').let { parts -> parts.size == 4 && parts[0] == "127" && parts.all { part -> part.toIntOrNull()?.let { it in 0..255 } == true } }
    }.getOrDefault(false)

    private fun isHttpUrl(value: String): Boolean = runCatching {
        URI(value).let { it.scheme?.lowercase(java.util.Locale.ROOT) in setOf("http", "https") && !it.host.isNullOrBlank() }
    }.getOrDefault(false)

    private fun toDnsTemplate(endpoint: String): String {
        val value = endpoint.trim()
        return when {
            value.contains("{?dns}") || value.contains("{dns}") -> value
            value.contains("?") -> "$value&dns={dns}"
            else -> "$value{?dns}"
        }
    }

    private class ProxyErrorDispatcher {
        val callbacks = WeakHashMap<CefriumBrowser, (Int) -> Unit>()
        var installed = false
    }

    private companion object {
        val PROXY_ERROR_LOCK = Any()
        val proxyErrorDispatchers = WeakHashMap<CefriumProfile, ProxyErrorDispatcher>()
        const val TAG = "NovaCefrium"
        const val MEDIA_POLL_MS = 900L
        const val CAPTURE_SETTLE_MS = 1_500L
        const val MAX_CAPTURE_BYTES = 24L * 1024L * 1024L
        const val MAX_CAPTURE_RESOURCES = 512
        const val MEDIA_PLAYING_SCRIPT =
            "Array.from(document.querySelectorAll('video,audio')).some(m => !m.paused && !m.ended && m.readyState >= 2)"
        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36"
    }
}
