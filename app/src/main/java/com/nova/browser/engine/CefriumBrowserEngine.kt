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
import com.cefrium.CefriumResourceInterceptor
import com.cefrium.CefriumContentRequest
import com.cefrium.CefriumContentResponse
import com.cefrium.CefriumNavigationClient
import com.cefrium.CefriumSecureDnsMode
import com.cefrium.CefriumProfile
import com.nova.browser.engine.BrowserNetworkRoute
import com.nova.browser.data.BrowserSettingsRepository
import com.nova.browser.data.FirewallRuleRepository
import com.nova.browser.data.OfflineCapturedResource
import com.nova.browser.data.OfflineSnapshotRecord
import com.nova.browser.data.OfflineSnapshotPolicy
import com.nova.browser.data.OfflineSnapshotRepository
import java.io.File
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URLConnection
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID

private object CefriumProxyFailureRegistry {
    private val callbacks = java.util.IdentityHashMap<CefriumBrowser, (Int, Boolean) -> Unit>()

    fun register(browser: CefriumBrowser, callback: (Int, Boolean) -> Unit) {
        synchronized(callbacks) { callbacks[browser] = callback }
    }

    fun unregister(browser: CefriumBrowser) {
        synchronized(callbacks) { callbacks.remove(browser) }
    }

    fun dispatch(browser: CefriumBrowser, error: Int, mainFrame: Boolean) {
        val callback = synchronized(callbacks) { callbacks[browser] }
        callback?.invoke(error, mainFrame)
    }
}

@Suppress("DEPRECATION")
private const val MAX_AI_PAGE_OBSERVATION_CHARS = 12_000

class CefriumBrowserEngine(
    activity: Activity,
    val networkRoute: BrowserNetworkRoute = BrowserNetworkRoute.DIRECT
) : BrowserEngine {
    private val browser: CefriumBrowser
    private val profile: CefriumProfile
    @Volatile private var activeVpnHost: String? = null
    @Volatile private var activeVpnGeneration: Long = 0L
    @Volatile private var protectedRouteFailed = false
    private val vpnEngineId = UUID.randomUUID().toString()
    var onProxyFailure: ((Int) -> Unit)? = null
    private val browserContext = activity.applicationContext
    private val firewallRuleRepository = FirewallRuleRepository(browserContext)
    override val view: View get() = browser.surfaceContainer
    override val type: EngineType = EngineType.CEFRIUM
    override val supportsDesktopMode: Boolean get() = true
    override val documentGeneration: Long get() = documentGenerationCounter.get()
    override var onPageStarted: ((String) -> Unit)? = null
    override var onPageFinished: ((String) -> Unit)? = null
    override var onPageError: ((String?) -> Unit)? = null
    override var onTitleChanged: ((String) -> Unit)? = null
    override var onInternalNavigation: ((String) -> Boolean)? = null
    var onExternalDownloadCompleted: ((String, String, String) -> Unit)? = null
    var onDownloadFailed: ((String) -> Unit)? = null
    var onMediaPlaybackChanged: ((Boolean) -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())
    private val offlineSnapshots = OfflineSnapshotRepository(activity.applicationContext)
    @Volatile private var dataSaverEnabled = false
    @Volatile private var offlineSnapshotId: String? = null
    @Volatile private var currentPageUrl = ""
    private val currentPageBytes = AtomicLong(0L)
    private val documentGenerationCounter = AtomicLong(0L)
    private val currentPageBlockedRequests = AtomicInteger(0)
    private val dataSaverStats = DataSaverStatsRepository(browserContext)
    private val resourceOwners = ConcurrentHashMap<String, String>()
    @Volatile private var captureState: CaptureState? = null
    var onPageDataUsageChanged: ((Long, Int) -> Unit)? = null
    var onOfflineCaptureFinished: ((OfflineSnapshotRecord?, String?) -> Unit)? = null

    private class CaptureState(initialUrl: String, val title: String) {
        @Volatile var targetUrl: String = initialUrl
        @Volatile var mainFrameSucceeded: Boolean = false
        @Volatile var overflow: Boolean = false
        val owners = ConcurrentHashMap<String, String>()
        val buffers = ConcurrentHashMap<String, ByteArrayOutputStream>()
        val resources = ConcurrentHashMap<String, OfflineCapturedResource>()
        val failedResources = AtomicInteger(0)
        val blockedResources = AtomicInteger(0)
        val bufferedBytes = AtomicLong(0L)
        @Volatile var lazyResourcesTriggered = false
    }
    private var active = false
    private var inPictureInPicture = false
    private var closed = false
    @Volatile private var mediaPlaying = false
    @Volatile private var safeGetNavigation = true
    private val completedDownloadIds = ConcurrentHashMap.newKeySet<Int>()
    @Volatile private var findResultCallback: ((FindInPageResult?) -> Unit)? = null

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
        dataSaverEnabled = settings.dataSaver && networkRoute != BrowserNetworkRoute.TOR
        BrowserFirewallRuntimeState.initialize(activity)
        val dnsMode = when {
            !settings.secureDnsEnabled -> CefriumSecureDnsMode.OFF
            settings.secureDnsStrict -> CefriumSecureDnsMode.SECURE
            else -> CefriumSecureDnsMode.AUTOMATIC
        }
        val dnsTemplate = if (settings.secureDnsEnabled) toDnsTemplate(settings.secureDnsUrl) else null
        if (!Cefrium.setSecureDns(dnsMode, dnsTemplate)) {
            android.util.Log.w(TAG, "Cefrium rejected the selected secure-DNS mode")
        }

        if (settings.trackingProtection) {
            runCatching {
                Cefrium.downloadAndLoadEasyList(activity.applicationContext)
                Cefrium.loadYouTubeAdRules()
            }.onFailure { android.util.Log.w(TAG, "Could not initialize Cefrium ad filters", it) }
        }

        // Guest uses a dedicated in-memory profile; proxy failure never falls back to direct.
        browser = if (networkRoute == BrowserNetworkRoute.TOR) {
            CefriumBrowser.createWithSurface(activity, true)
        } else {
            CefriumBrowser.createWithSurface(activity)
        }
        profile = browser.getProfile()
        try {
            configureNetworkRoute()
        } catch (error: Throwable) {
            CefriumProxyFailureRegistry.unregister(browser)
            runCatching { OneVpnProxyProvider.clearActiveProfileHost(vpnEngineId, activeVpnGeneration) }
            runCatching { if (!browser.isClosed()) browser.close() }
            throw error
        }
        browser.setResourceInterceptor(object : CefriumResourceInterceptor {
            override fun shouldBlockRequest(request: CefriumBrowser.ResourceRequest): Boolean {
                if (networkRoute != BrowserNetworkRoute.DIRECT &&
                    (protectedRouteFailed || BrowserNetworkRoutingPolicy.blocksLoopbackDestination(networkRoute, request.url))) return true
                if (offlineSnapshotId != null) return false
                if (BrowserFirewallRuntimeState.isEnabled(browserContext)) {
                    val firewallPolicy = firewallRuleRepository.policySnapshot()
                    if (BrowserFirewallPolicy.shouldBlock(request.url, firewallPolicy.rules, firewallPolicy.available)) {
                        BrowserFirewallRuntimeState.recordCustomRuleBlock(browserContext)
                        return true
                    }
                }
                val type = request.getType()
                if (dataSaverEnabled && DataSaverPolicy.shouldBlock(type.name)) {
                    currentPageBlockedRequests.incrementAndGet()
                    dataSaverStats.recordBlocked()
                    return true
                }
                if (isHttpUrl(request.url)) {
                    val requestUrl = request.url.substringBefore('#')
                    val owner = if (request.isMainFrame) requestUrl else request.topLevelUrl.orEmpty().substringBefore('#')
                    resourceOwners[requestUrl] = owner
                    if (request.method.equals("GET", true)) {
                        if (request.isMainFrame) captureState?.targetUrl = requestUrl
                        captureState?.owners?.set(requestUrl, owner)
                    }
                }
                return false
            }

            override fun onResponseData(url: String, chunk: ByteBuffer) {
                val state = captureState ?: return
                val normalizedUrl = url.substringBefore('#')
                if (state.owners[normalizedUrl] != state.targetUrl || state.overflow) return
                val source = chunk.asReadOnlyBuffer()
                val size = source.remaining()
                if (size <= 0) return
                state.bufferedBytes.addAndGet(size.toLong())
                val bytes = ByteArray(size)
                source.get(bytes)
                val output = state.buffers.computeIfAbsent(normalizedUrl) { ByteArrayOutputStream() }
                synchronized(output) { output.write(bytes) }
            }

            override fun onResourceRedirect(oldUrl: String, newUrl: String) {
                val state = captureState
                if (state != null) {
                    val oldOwner = state.owners.remove(oldUrl.substringBefore('#'))
                    if (oldUrl.substringBefore('#') == state.targetUrl) state.targetUrl = newUrl.substringBefore('#')
                    if (oldOwner != null) state.owners[newUrl.substringBefore('#')] =
                        if (oldOwner == oldUrl.substringBefore('#')) newUrl.substringBefore('#') else oldOwner
                }
                resourceOwners.remove(oldUrl.substringBefore('#'))?.let { owner ->
                    resourceOwners[newUrl.substringBefore('#')] =
                        if (owner == oldUrl.substringBefore('#')) newUrl.substringBefore('#') else owner
                }
            }

            override fun onResourceLoadComplete(url: String, statusCode: Int, receivedBytes: Long) {
                val normalizedUrl = url.substringBefore('#')
                val owner = resourceOwners.remove(normalizedUrl)
                val safeBytes = receivedBytes.coerceAtLeast(0L)
                if (dataSaverEnabled && offlineSnapshotId == null && safeBytes > 0L) {
                    dataSaverStats.recordReceived(safeBytes)
                }
                if (owner == currentPageUrl) {
                    currentPageBytes.addAndGet(safeBytes)
                    handler.post { onPageDataUsageChanged?.invoke(currentPageBytes.get(), currentPageBlockedRequests.get()) }
                }
                val state = captureState ?: return
                val captureOwner = state.owners.remove(normalizedUrl)
                if (captureOwner != state.targetUrl) return
                if (normalizedUrl == state.targetUrl) state.mainFrameSucceeded = OfflineSnapshotPolicy.isSuccessfulResourceStatus(statusCode)
                if (!OfflineSnapshotPolicy.isSuccessfulResourceStatus(statusCode)) {
                    state.failedResources.incrementAndGet()
                    state.buffers.remove(normalizedUrl)
                    return
                }
                val output = state.buffers.remove(normalizedUrl)
                val body = output?.let { synchronized(it) { it.toByteArray() } } ?: ByteArray(0)
                val mime = mimeTypeForUrl(normalizedUrl, normalizedUrl == state.targetUrl)
                if (!state.resources.containsKey(normalizedUrl) && state.resources.size >= MAX_CAPTURE_RESOURCES) {
                    state.overflow = true
                    state.buffers.clear()
                    state.resources.clear()
                    return
                }
                state.resources[normalizedUrl] = OfflineCapturedResource(normalizedUrl, mime, statusCode, body)
            }

            override fun onRequestFiltered(url: String, method: String, blocked: Boolean) {
                if (blocked) captureState?.blockedResources?.incrementAndGet()
            }

            override fun shouldInterceptRequest(request: CefriumContentRequest): CefriumContentResponse? {
                val snapshotId = offlineSnapshotId ?: return null
                if (!isHttpUrl(request.url)) return null
                if (!request.method.equals("GET", true) && !request.method.equals("HEAD", true)) {
                    return CefriumContentResponse("text/plain", ByteArrayInputStream("Offline pages only support GET and HEAD requests".toByteArray()))
                        .setStatus(405, "Method Not Allowed")
                }
                val stored = offlineSnapshots.openResource(snapshotId, request.url)
                    ?: return CefriumContentResponse("text/plain", ByteArrayInputStream("This resource was not saved for offline use".toByteArray()))
                        .setStatus(504, "Gateway Timeout")
                val responseBody = if (OfflineSnapshotPolicy.shouldReturnResponseBody(request.method)) {
                    stored.body
                } else {
                    runCatching { stored.body.close() }
                    ByteArrayInputStream(ByteArray(0))
                }
                return CefriumContentResponse(stored.mimeType, responseBody)
                    .setStatus(stored.statusCode, if (OfflineSnapshotPolicy.isSuccessfulResourceStatus(stored.statusCode)) "OK" else "Saved Response")
                    .setContentLength(stored.contentLength)
                    .also { if (stored.mimeType.startsWith("text/") || stored.mimeType.contains("javascript")) it.setCharset("utf-8") }
            }
        })
        browser.setAdBlockEnabled(settings.trackingProtection)
        browser.setJavaScriptEnabled(true)
        browser.setMediaSessionEnabled(true)
        installPrivacySignals(settings.globalPrivacyControl, settings.fingerprintingProtection)

        browser.setNavigationClient(object : CefriumNavigationClient {
            override fun onHttpAuthRequest(
                browser: CefriumBrowser,
                host: String,
                realm: String,
                port: Int,
                isProxy: Boolean,
                callback: CefriumBrowser.HttpAuthCallback
            ) {
                if (networkRoute == BrowserNetworkRoute.ONE_VPN && isProxy && OneVpnProxyProvider.isKnownHost(host)) {
                    callback.proceed(OneVpnProxyProvider.USERNAME, OneVpnProxyProvider.PASSWORD)
                } else callback.cancel()
            }
            override fun onBeforeNavigate(browser: CefriumBrowser, request: com.cefrium.CefriumNavigationRequest): Boolean {
                if (request.isForMainFrame && request.url == NOVA_QUICK_SETTINGS_URL) {
                    onInternalNavigation?.invoke(request.url)
                    return true
                }
                if (networkRoute != BrowserNetworkRoute.DIRECT &&
                    (protectedRouteFailed || BrowserNetworkRoutingPolicy.blocksLoopbackDestination(networkRoute, request.url))) return true
                if (request.isForMainFrame && offlineSnapshotId == null && BrowserFirewallRuntimeState.isEnabled()) {
                    val firewallPolicy = firewallRuleRepository.policySnapshot()
                    if (BrowserFirewallPolicy.shouldBlock(request.url, firewallPolicy.rules, firewallPolicy.available)) {
                        BrowserFirewallRuntimeState.recordCustomRuleBlock(browserContext)
                        onPageError?.invoke(request.url)
                        return true
                    }
                }
                if (request.isForMainFrame && (networkRoute == BrowserNetworkRoute.DIRECT || networkRoute == BrowserNetworkRoute.ONE_VPN)) {
                    val host = runCatching { URI(request.url).host }.getOrNull()
                    if (!host.isNullOrBlank()) {
                        val global = BrowserSettingsRepository(browserContext).read()
                        val site = com.nova.browser.data.SiteProtectionRepository(browserContext).read(
                            host, global.trackingProtection, true
                        )
                        browser.setJavaScriptEnabled(site.javascriptEnabled)
                        browser.setAdBlockEnabled(site.trackingProtectionEnabled)
                    }
                }
                safeGetNavigation = SafeEngineHandoffPolicy.nextIsSafe(
                    safeGetNavigation, request.method, request.isForMainFrame, request.isRedirect
                )
                val capture = captureState
                if (capture != null && request.isForMainFrame && !request.isRedirect &&
                    request.url.substringBefore('#') != capture.targetUrl) {
                    captureState = null
                    handler.removeCallbacks(finishCaptureRunnable)
                    handler.post { onOfflineCaptureFinished?.invoke(null, "Offline save cancelled because the page navigated") }
                }
                return false
            }
            override fun onUrlChanged(browser: CefriumBrowser, url: String) {
                    if (url.isNotBlank()) onPageStarted?.invoke(url)
            }
            override fun onLoadStart(browser: CefriumBrowser, url: String) {
                if (url.isNotBlank()) {
                    documentGenerationCounter.incrementAndGet()
                    currentPageUrl = url.substringBefore('#')
                    resourceOwners.clear()
                    currentPageBytes.set(0L)
                    currentPageBlockedRequests.set(0)
                    captureState?.let { if (isHttpUrl(url)) it.targetUrl = url.substringBefore('#') }
                    onPageStarted?.invoke(url)
                }
            }
            override fun onLoadError(browser: CefriumBrowser, error: com.cefrium.CefriumLoadError) {
                captureState?.mainFrameSucceeded = false
                onPageError?.invoke(browser.url)
                scheduleCaptureFinish()
            }
            override fun onLoadingStateChanged(browser: CefriumBrowser, loading: Boolean, canGoBack: Boolean, canGoForward: Boolean) {
                if (!loading) {
                    browser.url.orEmpty().takeIf { it.isNotBlank() }?.let { onPageFinished?.invoke(it) }
                    scheduleCaptureFinish()
                    val bytes = currentPageBytes.get()
                    val blocked = currentPageBlockedRequests.get()
                    onPageDataUsageChanged?.invoke(bytes, blocked)
                }
            }
        })

        browser.setOnTitleChangedListener { title ->
            if (!title.isNullOrBlank()) onTitleChanged?.invoke(title)
        }
        browser.setOnFindResultListener(object : CefriumBrowser.OnFindResultListener {
            override fun onFindResult(activeMatch: Int, totalMatches: Int) {
                findResultCallback?.invoke(FindInPageResult(activeMatch, totalMatches))
            }
        })

        browser.setDownloadClient(object : CefriumDownloadClient {
            override fun onBeforeDownload(
                browser: CefriumBrowser,
                item: CefriumBrowser.DownloadItem,
                callback: CefriumBrowser.BeforeDownloadCallback
            ) {
                if (networkRoute == BrowserNetworkRoute.TOR) {
                    callback.cancel()
                    return
                }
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
        registerProxyFailureCallback()
    }

    private fun registerProxyFailureCallback() {
        if (networkRoute != BrowserNetworkRoute.DIRECT) {
            CefriumProxyFailureRegistry.register(browser) { error, mainFrame ->
                protectedRouteFailed = true
                if (mainFrame) handler.post { if (!closed) onProxyFailure?.invoke(error) }
            }
        }
    }

    private fun configureNetworkRoute() {
        profile.setProxyErrorListener { failedBrowser, _, error, mainFrame ->
            CefriumProxyFailureRegistry.dispatch(failedBrowser, error, mainFrame)
        }
        when (networkRoute) {
            BrowserNetworkRoute.DIRECT -> {
                profile.clearProxy()
                OneVpnProxyProvider.clearActiveProfileHost(vpnEngineId)
                profile.setWebRtcIpHandlingPolicy(CefriumProfile.WEBRTC_DEFAULT)
            }
            BrowserNetworkRoute.ONE_VPN -> {
                activeVpnHost = OneVpnProxyProvider.initialHost()
                check(profile.setProxy("https://${activeVpnHost}:443")) {
                    "Cefrium rejected the 1VPN HTTPS proxy; browsing was stopped to prevent a direct connection"
                }
                check(profile.setWebRtcIpHandlingPolicy(CefriumProfile.WEBRTC_DISABLE_NON_PROXIED_UDP)) {
                    "Cefrium could not disable WebRTC paths that bypass the 1VPN proxy"
                }
                activeVpnGeneration = OneVpnProxyProvider.setActiveProfileHost(vpnEngineId, activeVpnHost)
                OneVpnProxyProvider.refreshHosts { host ->
                    android.os.Handler(Looper.getMainLooper()).post {
                        if (!closed && host != activeVpnHost) {
                            val previousHost = activeVpnHost
                            val nextGeneration = OneVpnProxyProvider.updateActiveProfileHost(
                                vpnEngineId, previousHost, host, activeVpnGeneration
                            ) {
                                val applied = profile.setProxy("https://$host:443")
                                if (applied) protectedRouteFailed = false
                                applied
                            }
                            if (nextGeneration != null) {
                                activeVpnHost = host
                                activeVpnGeneration = nextGeneration
                            }
                        }
                    }
                }
            }
            BrowserNetworkRoute.TOR -> {
                check(profile.setProxy("socks5://${TorProxyAvailability.SOCKS_HOST}:${TorProxyAvailability.SOCKS_PORT}")) {
                    "Cefrium rejected the Orbot SOCKS proxy; Guest mode browsing was stopped"
                }
                check(profile.setWebRtcIpHandlingPolicy(CefriumProfile.WEBRTC_DISABLE_NON_PROXIED_UDP)) {
                    "Cefrium could not disable WebRTC paths that bypass Tor"
                }
            }
        }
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

    override fun updateNativeConnectivity(online: Boolean) {
        if (closed || !browser.url.orEmpty().startsWith("data:text/html;base64,")) return
        runCatching {
            browser.evaluateJavaScript(
                "window.__novaSetNativeOnline && window.__novaSetNativeOnline($online)",
                ValueCallback { }
            )
        }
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
        val state = captureState ?: return
        handler.removeCallbacks(finishCaptureRunnable)
        if (!state.lazyResourcesTriggered && state.mainFrameSucceeded) {
            state.lazyResourcesTriggered = true
            runCatching { browser.evaluateJavaScript(OFFLINE_LAZY_RESOURCE_SCRIPT, ValueCallback { }) }
            handler.postDelayed(finishCaptureRunnable, CAPTURE_LAZY_SETTLE_MS)
        } else {
            handler.postDelayed(finishCaptureRunnable, CAPTURE_SETTLE_MS)
        }
    }

    private val finishCaptureRunnable = Runnable { finishOfflineCapture() }

    private fun finishOfflineCapture() {
        val state = captureState ?: return
        captureState = null
        if (!state.mainFrameSucceeded || state.overflow || state.resources[state.targetUrl] == null) {
            val reason = when {
                state.overflow -> "The page exceeded the offline capture resource-count limit (512 resources)"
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
    override fun extractPageText(callback: (String?) -> Unit) = extractPageContent(false, callback)

    override fun extractAgentPageContext(callback: (String?) -> Unit) = extractPageContent(true, callback)

    private fun extractPageContent(includeFieldHints: Boolean, callback: (String?) -> Unit) {
        if (closed) { callback(null); return }
        val includeHints = if (includeFieldHints) "true" else "false"
        val script = """
            JSON.stringify((() => {
                const includeFieldHints = $includeHints;
                const visible = el => {
                    const style = getComputedStyle(el);
                    const rect = el.getBoundingClientRect();
                    return style.display !== 'none' && style.visibility !== 'hidden' && rect.width > 0 && rect.height > 0;
                };
                const labelOf = el => (el.labels ? Array.from(el.labels).map(label => (label.innerText || '').trim()).filter(Boolean).join(' ') : '') || el.getAttribute('aria-label') || el.getAttribute('placeholder') || el.name || el.id || '';
                const sensitive = el => /password|token|secret|cvv|cvc|cc-(number|csc|exp|name|type)|card.?number|credit.?card|one-time-code|verification|auth.?code|security.?code|passcode|pin.?code|mfa|2fa|otp|authenticator/i.test([el.name, el.id, el.autocomplete, el.getAttribute('aria-label'), el.getAttribute('placeholder'), labelOf(el)].join(' '));
                const textEntry = el => el.isContentEditable || el.tagName.toLowerCase() === 'textarea' ||
                    (el.tagName.toLowerCase() === 'input' && ['text','search','email','url','tel'].includes(String(el.type || 'text').toLowerCase()));
                const fields = includeFieldHints ? Array.from(document.querySelectorAll('input,textarea,[contenteditable]'))
                    .filter(el => visible(el) && textEntry(el) && !sensitive(el) && !el.disabled && !el.readOnly)
                    .map(el => { const label = labelOf(el); return label ? label + ' (' + (el.type || (el.isContentEditable ? 'editable' : el.tagName.toLowerCase())) + ')' : null; })
                    .filter(Boolean).slice(0, 40) : [];
                const links = includeFieldHints ? Array.from(document.querySelectorAll('a[href]'))
                    .filter(el => visible(el))
                    .map(el => {
                        try {
                            const url = new URL(el.href, location.href);
                            if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password) return null;
                            const sensitiveQuery = /^(token|access_token|refresh_token|auth|authorization|api_key|apikey|key|secret|password|signature|sig|session|code|awsaccesskeyid|googleaccessid|policy|key-pair-id)$/i;
                            const keys = Array.from(url.searchParams.keys());
                            if (keys.some(key => sensitiveQuery.test(key) || /^(x-amz-|x-goog-)/i.test(key))) return null;
                            const label = (el.innerText || el.getAttribute('aria-label') || 'Link').trim().slice(0, 100);
                            return label + ' — ' + url.href.slice(0, 500);
                        } catch (_) { return null; }
                    }).filter(Boolean).slice(0, 20) : [];
                const visibleText = [];
                const walk = (node, editable = false) => {
                    if (node.nodeType === Node.TEXT_NODE) { if (!editable && node.nodeValue) visibleText.push(node.nodeValue); return; }
                    if (node.nodeType !== Node.ELEMENT_NODE) return;
                    const el = node, tag = el.tagName.toLowerCase();
                    if (['script','style','noscript','template','input','textarea','select','option'].includes(tag)) return;
                    if (el.hidden || el.getAttribute('aria-hidden') === 'true') return;
                    const style = getComputedStyle(el);
                    if (style.display === 'none' || style.visibility === 'hidden' || style.visibility === 'collapse' || Number(style.opacity) === 0) return;
                    const isEditable = editable || el.isContentEditable || (el.hasAttribute('contenteditable') && el.getAttribute('contenteditable') !== 'false');
                    for (const child of el.childNodes) walk(child, isEditable);
                    if (['p','div','li','br','section','article','h1','h2','h3','h4','tr'].includes(tag)) visibleText.push('\n');
                };
                if (document.body) walk(document.body);
                const body = visibleText.join('').replace(/[\t\r ]+/g,' ').replace(/\n{3,}/g,'\n\n').trim();
                const fieldText = fields.length ? '\n\nVisible editable fields:\n' + fields.join('\n') : '';
                const linkText = links.length ? '\n\nVisible HTTP(S) links:\n' + links.join('\n') : '';
                return {title: (document.title || '').slice(0, 300), text: body.slice(0, 7000) + fieldText.slice(0, 3000) + linkText.slice(0, 4000)};
            })())
        """.trimIndent()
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
                callback(listOf(title, text).filter { it.isNotBlank() }.joinToString("\n\n").take(MAX_AI_PAGE_OBSERVATION_CHARS).ifBlank { null })
            })
        }.onFailure { callback(null) }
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
        val cancelled = AtomicBoolean(false)
        handler.post {
            if (cancelled.get()) return@post
            if (closed || !active || browser.isClosed()) {
                callback(BrowserPageActionResult(false, "The target page is not the active browser tab."))
                return@post
            }
            val pageUrl = runCatching { browser.url.orEmpty() }.getOrDefault("")
            val isHttpPage = runCatching {
                val uri = URI(pageUrl)
                uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank()
            }.getOrDefault(false)
            if (!isHttpPage) {
                callback(BrowserPageActionResult(false, "Page actions are available only on HTTP(S) pages."))
                return@post
            }
            runCatching {
                browser.evaluateJavaScript(
                    BrowserPageActionScripts.build(normalizedAction),
                    ValueCallback { raw ->
                        if (!cancelled.get()) callback(BrowserPageActionScripts.parseResult(raw))
                    }
                )
            }.onFailure {
                if (!cancelled.get()) callback(BrowserPageActionResult(false, "The page action could not be dispatched."))
            }
        }
        return { cancelled.set(true) }
    }

    override fun goBack() { safeGetNavigation = false; if (browser.canGoBack()) browser.goBack() }
    override fun goForward() { safeGetNavigation = false; if (browser.canGoForward()) browser.goForward() }
    override fun reload() { safeGetNavigation = false; browser.reload() }

    override fun findInPage(query: String?, forward: Boolean, isNewSearch: Boolean, callback: (FindInPageResult?) -> Unit) {
        val text = query?.trim().orEmpty()
        if (text.isEmpty() || closed || browser.isClosed()) {
            callback(null)
            return
        }
        findResultCallback = callback
        browser.find(text, forward, false, !isNewSearch)
    }

    override fun clearFindInPage() {
        findResultCallback = null
        if (!closed && !browser.isClosed()) browser.stopFinding(true)
    }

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
        findResultCallback = null
        if (closed) return
        handler.removeCallbacksAndMessages(null)
        mediaPlaying = false
        runCatching { onMediaPlaybackChanged?.invoke(false) }
        if (networkRoute == BrowserNetworkRoute.ONE_VPN) {
            OneVpnProxyProvider.clearActiveProfileHost(vpnEngineId, activeVpnGeneration)
        }
        CefriumProxyFailureRegistry.unregister(browser)
        try {
            if (!browser.isClosed()) browser.close()
            closed = true
        } catch (error: Throwable) {
            registerProxyFailureCallback()
            throw error
        }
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

    private companion object {
        const val TAG = "NovaCefrium"
        const val MEDIA_POLL_MS = 900L
        const val CAPTURE_SETTLE_MS = 1_500L
        const val CAPTURE_LAZY_SETTLE_MS = 5_000L
        val OFFLINE_LAZY_RESOURCE_SCRIPT = """
            (() => {
              try {
                const root = document.scrollingElement || document.documentElement;
                document.querySelectorAll('img[loading="lazy"],iframe[loading="lazy"]').forEach(node => { node.loading = 'eager'; });
                const oldX = window.scrollX, oldY = window.scrollY;
                const maxY = Math.max(root ? root.scrollHeight : 0, document.body ? document.body.scrollHeight : 0);
                const step = Math.max(320, window.innerHeight || 600);
                let y = 0, count = 0;
                const tick = () => {
                  window.scrollTo(oldX, y);
                  y += step;
                  count += 1;
                  if (y <= maxY && count < 24) window.setTimeout(tick, 140);
                  else window.setTimeout(() => window.scrollTo(oldX, oldY), 180);
                };
                tick();
                return true;
              } catch (_) { return false; }
            })();
        """.trimIndent()
        const val MAX_CAPTURE_RESOURCES = 512
        const val MEDIA_PLAYING_SCRIPT =
            "Array.from(document.querySelectorAll('video,audio')).some(m => !m.paused && !m.ended && m.readyState >= 2)"
        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36"
    }
}
