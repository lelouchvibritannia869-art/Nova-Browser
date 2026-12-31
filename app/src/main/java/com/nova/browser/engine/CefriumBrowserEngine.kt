package com.nova.browser.engine

import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.ValueCallback
import com.cefrium.Cefrium
import com.cefrium.CefriumBrowser
import com.cefrium.CefriumContentRequest
import com.cefrium.CefriumContentResponse
import com.cefrium.CefriumNavigationClient
import com.cefrium.CefriumResourceInterceptor
import com.cefrium.CefriumSecureDnsMode
import com.nova.browser.data.BrowserSettingsRepository
import com.nova.browser.data.FirewallRuleRepository
import com.nova.browser.data.OfflineCapturedResource
import com.nova.browser.data.OfflineSnapshotPolicy
import com.nova.browser.data.OfflineSnapshotRecord
import com.nova.browser.data.OfflineSnapshotRepository
import com.nova.browser.engine.BrowserNetworkRoute
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONObject
import org.json.JSONTokener

@Suppress("DEPRECATION")
private const val MAX_AI_PAGE_OBSERVATION_CHARS = 12_000

class CefriumBrowserEngine(
    activity: Activity,
    override val networkRoute: BrowserNetworkRoute = BrowserNetworkRoute.DIRECT
) : BrowserEngine {
    private val browser: CefriumBrowser
    private lateinit var networkRouteController: CefriumNetworkRouteController
    var onProxyFailure: ((Int) -> Unit)? = null
    private val browserContext = activity.applicationContext
    private val firewallRuleRepository = FirewallRuleRepository(browserContext)
    override val view: View get() = browser.surfaceContainer
    override val type: EngineType = EngineType.CEFRIUM
    private val stateHub = BrowserEngineStateHub(type)
    override val stateSnapshot: BrowserEngineState get() = stateHub.snapshot
    override fun observe(observer: BrowserEngineObserver): AutoCloseable = stateHub.observe(observer)
    override val supportsDesktopMode: Boolean get() = true
    override val capabilities: BrowserEngineCapabilities get() = BrowserEngineCapabilities(
        stopLoading = supportsStopLoading,
        desktopMode = supportsDesktopMode,
        findInPage = true,
        pageText = true,
        pageActions = true,
        downloads = true,
        sitePermissions = false,
        stateObservation = true,
        structuredErrors = true
    )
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
    private val pageResourceAccounting = CefriumPageResourceAccounting()
    private val currentPageUrl get() = pageResourceAccounting.currentPageUrl
    private val currentPageBytes get() = pageResourceAccounting.currentPageBytes
    private val currentPageBlockedRequests get() = pageResourceAccounting.currentPageBlockedRequests
    private val documentGenerationCounter = AtomicLong(0L)
    private val pendingNavigationTracker = CefriumPendingNavigationTracker()
    private val dataSaverStats = DataSaverStatsRepository(browserContext)
    @Volatile private var captureState: CefriumOfflineCaptureState? = null
    var onPageDataUsageChanged: ((CefriumPageDataUsage) -> Unit)? = null
    var onOfflineCaptureFinished: ((OfflineSnapshotRecord?, String?) -> Unit)? = null

    private var active = false
    private var inPictureInPicture = false
    @Volatile private var closing = false
    @Volatile private var closed = false
    private val isShuttingDown: Boolean get() = closing || closed
    @Volatile private var mediaPlaying = false
    @Volatile private var safeGetNavigation = true
    @Volatile private var findResultCallback: ((FindInPageResult?) -> Unit)? = null

    private val mediaPoll = object : Runnable {
        override fun run() {
            if (isShuttingDown || (!active && !inPictureInPicture)) return
            runCatching {
                browser.evaluateJavaScript(MEDIA_PLAYING_SCRIPT, ValueCallback { result ->
                    val playing = result?.trim()?.trim('"') == "true"
                    if (!isShuttingDown && playing != mediaPlaying) {
                        mediaPlaying = playing
                        onMediaPlaybackChanged?.invoke(playing)
                    }
                    if (!isShuttingDown && (active || inPictureInPicture)) handler.postDelayed(this, MEDIA_POLL_MS)
                })
            }.onFailure {
                if (!isShuttingDown && (active || inPictureInPicture)) handler.postDelayed(this, MEDIA_POLL_MS)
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
        val dnsTemplate = if (settings.secureDnsEnabled) CefriumBrowserEnginePolicies.toDnsTemplate(settings.secureDnsUrl) else null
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
        val browserProfile = browser.getProfile()
        networkRouteController = CefriumNetworkRouteController(browser, browserProfile, networkRoute) { error, mainFrame ->
            if (mainFrame) handler.post {
                if (!isShuttingDown) {
                    stateHub.navigationFailed(browser.url, BrowserEngineError(
                        BrowserEngineErrorKind.NETWORK, browser.url,
                        "Configured proxy route failed (network error $error)", retryable = true
                    ))
                    onProxyFailure?.invoke(error)
                }
            }
        }
        try {
            networkRouteController.configure()
        } catch (error: Throwable) {
            networkRouteController.close()
            runCatching { if (!browser.isClosed()) browser.close() }
            throw error
        }
        browser.setResourceInterceptor(object : CefriumResourceInterceptor {
            override fun shouldBlockRequest(request: CefriumBrowser.ResourceRequest): Boolean {
                if (isShuttingDown) return true
                if (networkRouteController.blocksRequest(request.url)) return true
                if (offlineSnapshotId != null) return false
                if (BrowserFirewallRuntimeState.isEnabled(browserContext)) {
                    val firewallPolicy = firewallRuleRepository.policySnapshot()
                    if (BrowserFirewallPolicy.shouldBlock(request.url, firewallPolicy.rules, firewallPolicy.available)) {
                        BrowserFirewallRuntimeState.recordCustomRuleBlock(browserContext)
                        return true
                    }
                }
                val isHttpRequest = CefriumBrowserEnginePolicies.isHttpUrl(request.url)
                val requestUrl = if (isHttpRequest) request.url.substringBefore('#') else ""
                val owner = if (!isHttpRequest) "" else if (request.isMainFrame) {
                    requestUrl
                } else {
                    request.topLevelUrl.orEmpty().substringBefore('#')
                }
                val requestGeneration = if (isHttpRequest) {
                    pageGenerationForRequest(request, requestUrl)
                } else {
                    documentGenerationCounter.get()
                }
                val type = request.getType()
                if (dataSaverEnabled && DataSaverPolicy.shouldBlock(type.name)) {
                    if (isHttpRequest && owner.isNotBlank()) {
                        pageResourceAccounting.recordBlockedRequest(owner, requestGeneration)
                    }
                    dataSaverStats.recordBlocked()
                    return true
                }
                if (isHttpRequest) {
                    pageResourceAccounting.registerResource(requestUrl, owner, requestGeneration, request.isMainFrame)
                    if (request.method.equals("GET", true)) {
                        val state = captureState
                        if (request.isMainFrame) state?.targetUrl = requestUrl
                        state?.registerOwner(requestUrl, owner)
                    }
                }
                return false
            }

            override fun onResponseData(url: String, chunk: ByteBuffer) {
                if (isShuttingDown) return
                val state = captureState ?: return
                val normalizedUrl = url.substringBefore('#')
                if (state.owners[normalizedUrl] != state.targetUrl || state.overflow) return
                val source = chunk.asReadOnlyBuffer()
                val size = source.remaining()
                if (size <= 0) return
                if (!state.reserveBytes(size.toLong())) return
                val bytes = ByteArray(size)
                source.get(bytes)
                val output = state.buffers.computeIfAbsent(normalizedUrl) { ByteArrayOutputStream() }
                synchronized(output) { output.write(bytes) }
            }

            override fun onResourceRedirect(oldUrl: String, newUrl: String) {
                if (isShuttingDown) return
                val state = captureState
                if (state != null) {
                    val oldOwner = state.owners.remove(oldUrl.substringBefore('#'))
                    if (oldUrl.substringBefore('#') == state.targetUrl) state.targetUrl = newUrl.substringBefore('#')
                    if (oldOwner != null) {
                        state.registerOwner(
                            newUrl,
                            if (oldOwner == oldUrl.substringBefore('#')) newUrl.substringBefore('#') else oldOwner
                        )
                    }
                }
                pendingNavigationTracker.redirect(oldUrl, newUrl)
                pageResourceAccounting.redirectResource(oldUrl, newUrl)
            }

            override fun onResourceLoadComplete(url: String, statusCode: Int, receivedBytes: Long) {
                if (isShuttingDown) return
                val normalizedUrl = url.substringBefore('#')
                val safeBytes = receivedBytes.coerceAtLeast(0L)
                if (dataSaverEnabled && offlineSnapshotId == null && safeBytes > 0L) {
                    dataSaverStats.recordReceived(safeBytes)
                }
                if (pageResourceAccounting.completeResource(normalizedUrl, safeBytes)) {
                    val generation = pageResourceAccounting.currentGeneration
                    handler.post {
                        if (!isShuttingDown && pageResourceAccounting.currentGeneration == generation) {
                            onPageDataUsageChanged?.invoke(pageDataUsage())
                        }
                    }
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
                val mime = CefriumBrowserEnginePolicies.mimeTypeForUrl(normalizedUrl, normalizedUrl == state.targetUrl)
                if (!state.resources.containsKey(normalizedUrl) && state.resources.size >= MAX_CAPTURE_RESOURCES) {
                    state.overflow = true
                    state.buffers.clear()
                    state.resources.clear()
                    return
                }
                state.resources[normalizedUrl] = OfflineCapturedResource(normalizedUrl, mime, statusCode, body)
            }

            override fun onRequestFiltered(url: String, method: String, blocked: Boolean) {
                if (isShuttingDown) return
                if (blocked) captureState?.blockedResources?.incrementAndGet()
            }

            override fun shouldInterceptRequest(request: CefriumContentRequest): CefriumContentResponse? {
                if (isShuttingDown) return null
                val snapshotId = offlineSnapshotId ?: return null
                if (!CefriumBrowserEnginePolicies.isHttpUrl(request.url)) return null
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
                if (isShuttingDown) {
                    callback.cancel()
                    return
                }
                if (networkRoute == BrowserNetworkRoute.ONE_VPN && isProxy && OneVpnProxyProvider.isKnownHost(host)) {
                    callback.proceed(OneVpnProxyProvider.USERNAME, OneVpnProxyProvider.PASSWORD)
                } else callback.cancel()
            }
            override fun onBeforeNavigate(browser: CefriumBrowser, request: com.cefrium.CefriumNavigationRequest): Boolean {
                if (isShuttingDown) return true
                if (request.isForMainFrame && request.url == NOVA_QUICK_SETTINGS_URL) {
                    onInternalNavigation?.invoke(request.url)
                    return true
                }
                if (networkRouteController.blocksRequest(request.url)) return true
                if (request.isForMainFrame && offlineSnapshotId == null && BrowserFirewallRuntimeState.isEnabled()) {
                    val firewallPolicy = firewallRuleRepository.policySnapshot()
                    if (BrowserFirewallPolicy.shouldBlock(request.url, firewallPolicy.rules, firewallPolicy.available)) {
                        BrowserFirewallRuntimeState.recordCustomRuleBlock(browserContext)
                        stateHub.navigationFailed(request.url, BrowserEngineError(
                            BrowserEngineErrorKind.POLICY, request.url,
                            "Navigation was blocked by Nova's firewall policy", retryable = false
                        ))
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
                if (isShuttingDown) return
                if (url.isNotBlank()) {
                    stateHub.urlChanged(url)
                    stateHub.historyChanged(browser.canGoBack(), browser.canGoForward())
                    onPageStarted?.invoke(url)
                }
            }
            override fun onLoadStart(browser: CefriumBrowser, url: String) {
                if (isShuttingDown) return
                if (url.isNotBlank()) {
                    val normalizedUrl = url.substringBefore('#')
                    val start = pendingNavigationTracker.consumeLoadStart(
                        normalizedUrl, documentGenerationCounter.get()
                    )
                    val wasPreviouslySeen = start is PendingNavigationStart.Missing &&
                        pageResourceAccounting.hasSeenDocumentUrl(normalizedUrl)
                    val decision = CefriumLoadStartGenerationPolicy.resolve(
                        start, documentGenerationCounter, wasPreviouslySeen
                    ) ?: return
                    if (decision.markPageUrlAmbiguous) markPageResourceUrlAmbiguous(normalizedUrl)
                    val generation = decision.generation
                    pageResourceAccounting.beginNavigation(url, generation)
                    captureState?.let { if (CefriumBrowserEnginePolicies.isHttpUrl(url)) it.targetUrl = normalizedUrl }
                    stateHub.navigationStarted(url)
                    stateHub.historyChanged(browser.canGoBack(), browser.canGoForward())
                    onPageStarted?.invoke(url)
                }
            }
            override fun onLoadError(browser: CefriumBrowser, error: com.cefrium.CefriumLoadError) {
                if (isShuttingDown) return
                pendingNavigationTracker.remove(browser.url.orEmpty())
                captureState?.mainFrameSucceeded = false
                stateHub.navigationFailed(browser.url, BrowserEngineError(
                    BrowserEngineErrorKind.NETWORK, browser.url, error.toString(), retryable = true
                ))
                onPageError?.invoke(browser.url)
                scheduleCaptureFinish()
            }
            override fun onLoadingStateChanged(browser: CefriumBrowser, loading: Boolean, canGoBack: Boolean, canGoForward: Boolean) {
                if (isShuttingDown) return
                stateHub.historyChanged(canGoBack, canGoForward)
                if (!loading) {
                    pendingNavigationTracker.remove(browser.url.orEmpty())
                    browser.url.orEmpty().takeIf { it.isNotBlank() }?.let {
                        stateHub.navigationFinished(it)
                        onPageFinished?.invoke(it)
                    }
                    scheduleCaptureFinish()
                    onPageDataUsageChanged?.invoke(pageDataUsage())
                }
            }
        })

        browser.setOnTitleChangedListener { title ->
            if (!isShuttingDown && !title.isNullOrBlank()) {
                stateHub.titleChanged(title)
                onTitleChanged?.invoke(title)
            }
        }
        browser.setOnFindResultListener(object : CefriumBrowser.OnFindResultListener {
            override fun onFindResult(activeMatch: Int, totalMatches: Int) {
                if (!isShuttingDown) findResultCallback?.invoke(FindInPageResult(activeMatch, totalMatches))
            }
        })

        CefriumDownloadCoordinator(
            activity = activity,
            networkRoute = networkRoute,
            isShuttingDown = { isShuttingDown },
            onCompleted = { url, name, path -> onExternalDownloadCompleted?.invoke(url, name, path) },
            onFailed = { url -> onDownloadFailed?.invoke(url) }
        ).attach(browser)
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
        if (isShuttingDown || !browser.url.orEmpty().startsWith("data:text/html;base64,")) return
        runCatching {
            browser.evaluateJavaScript(
                "window.__novaSetNativeOnline && window.__novaSetNativeOnline($online)",
                ValueCallback { }
            )
        }
    }

    override fun loadUrl(url: String) {
        if (isShuttingDown) return
        if (offlineSnapshotId != null) {
            offlineSnapshotId = null
            browser.setAdBlockEnabled(BrowserSettingsRepository(browserContext).read().trackingProtection)
        }
        safeGetNavigation = true
        reserveNavigation(url)
        browser.loadUrl(url)
    }

    private fun reserveNavigation(url: String): Long {
        val generation = documentGenerationCounter.incrementAndGet()
        pendingNavigationTracker.reserve(url, generation)
        pageResourceAccounting.beginNavigation(url, generation)
        return generation
    }

    private fun markPageResourceUrlAmbiguous(url: String) {
        val generation = pageResourceAccounting.currentGeneration
        if (!pageResourceAccounting.markPageUrlAmbiguous(url)) return
        handler.post {
            if (!isShuttingDown && pageResourceAccounting.currentGeneration == generation) {
                onPageDataUsageChanged?.invoke(pageDataUsage())
            }
        }
    }

    private fun pageGenerationForRequest(request: CefriumBrowser.ResourceRequest, requestUrl: String): Long {
        if (!request.isMainFrame) return documentGenerationCounter.get()
        return when (val resolution = pendingNavigationTracker.resolveRequest(
            requestUrl, pageResourceAccounting.hasSeenDocumentUrl(requestUrl)
        )) {
            is PendingNavigationRequestResolution.Matched -> resolution.generation
            PendingNavigationRequestResolution.PreviouslySeen -> {
                markPageResourceUrlAmbiguous(requestUrl)
                documentGenerationCounter.get()
            }
            PendingNavigationRequestResolution.New -> reserveNavigation(requestUrl)
        }
    }

    fun saveCurrentPageOffline(title: String) {
        if (isShuttingDown) {
            onOfflineCaptureFinished?.invoke(null, "Browser is closing")
            return
        }
        val url = browser.url.orEmpty()
        if (!CefriumBrowserEnginePolicies.isHttpUrl(url)) {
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
        captureState = CefriumOfflineCaptureState(url.substringBefore('#'), title.ifBlank { url })
        browser.reload()
    }

    fun openOfflineSnapshot(snapshotId: String): Boolean {
        if (isShuttingDown) return false
        val record = offlineSnapshots.find(snapshotId) ?: return false
        if (!offlineSnapshots.verifySnapshot(snapshotId)) return false
        offlineSnapshotId = snapshotId
        browser.setAdBlockEnabled(false)
        browser.loadUrl(record.originalUrl)
        return true
    }

    fun exitOfflineMode(): Boolean {
        if (isShuttingDown || offlineSnapshotId == null) return false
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
    fun pageDataUsage(): CefriumPageDataUsage = pageResourceAccounting.snapshot()

    private fun scheduleCaptureFinish() {
        if (isShuttingDown) return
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
        if (isShuttingDown) return
        val state = captureState ?: return
        captureState = null
        if (!state.mainFrameSucceeded || state.overflow || state.resources[state.targetUrl] == null) {
            val reason = when {
                state.overflow -> "The page exceeded the offline capture resource or memory limit (512 resources or 16 MiB)"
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
        if (isShuttingDown) { callback(null); return }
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
            if (isShuttingDown || !active || browser.isClosed()) {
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

    override fun goBack() {
        if (isShuttingDown) return
        safeGetNavigation = false
        if (browser.canGoBack()) browser.goBack()
    }

    override fun goForward() {
        if (isShuttingDown) return
        safeGetNavigation = false
        if (browser.canGoForward()) browser.goForward()
    }

    override fun reload() {
        if (isShuttingDown) return
        safeGetNavigation = false
        browser.reload()
    }

    override fun findInPage(query: String?, forward: Boolean, isNewSearch: Boolean, callback: (FindInPageResult?) -> Unit) {
        val text = query?.trim().orEmpty()
        if (text.isEmpty() || isShuttingDown || browser.isClosed()) {
            callback(null)
            return
        }
        findResultCallback = callback
        browser.find(text, forward, false, !isNewSearch)
    }

    override fun clearFindInPage() {
        findResultCallback = null
        if (!isShuttingDown && !browser.isClosed()) browser.stopFinding(true)
    }

    override fun canSafelyHandoffCurrentPage(): Boolean {
        if (isShuttingDown || !safeGetNavigation || browser.isClosed()) return false
        return runCatching {
            val uri = URI(browser.url.orEmpty())
            uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank()
        }.getOrDefault(false)
    }

    override fun setActive(active: Boolean) {
        if (isShuttingDown) return
        this.active = active
        if (!browser.isClosed()) browser.setPageVisible(active || inPictureInPicture)
        if (active || inPictureInPicture) scheduleMediaPoll() else {
            handler.removeCallbacks(mediaPoll)
            if (mediaPlaying) { mediaPlaying = false; onMediaPlaybackChanged?.invoke(false) }
        }
    }

    override fun onPictureInPictureModeChanged(enabled: Boolean) {
        if (isShuttingDown) return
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
        if (!isShuttingDown && !browser.isClosed()) browser.setUserAgentOverride(if (enabled) DESKTOP_USER_AGENT else null)
    }

    override fun isMediaPlaying(): Boolean =
        !isShuttingDown && (mediaPlaying || (!browser.isClosed() && browser.isPlayingAudio()))

    override fun onHostPause() {
        if (!isShuttingDown && !browser.isClosed() && !inPictureInPicture) {
            handler.removeCallbacks(mediaPoll)
            browser.onPause()
        }
    }

    override fun onHostStop() {
        if (!isShuttingDown && !browser.isClosed()) {
            handler.removeCallbacks(mediaPoll)
            browser.onPause()
        }
    }
    override fun onHostResume() {
        if (!isShuttingDown && !browser.isClosed()) {
            browser.onResume()
            if (active || inPictureInPicture) scheduleMediaPoll()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean =
        !isShuttingDown && browser.onActivityResult(requestCode, resultCode, data)

    @Suppress("UNCHECKED_CAST")
    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ): Boolean = !isShuttingDown &&
        browser.onRequestPermissionsResult(requestCode, permissions as Array<String>, grantResults)

    private fun scheduleMediaPoll() {
        if (!isShuttingDown) { handler.removeCallbacks(mediaPoll); handler.post(mediaPoll) }
    }

    override fun close() {
        if (isShuttingDown) return
        closing = true
        handler.removeCallbacks(finishCaptureRunnable)
        captureState = null
        pageResourceAccounting.clear()
        pendingNavigationTracker.clear()
        findResultCallback = null
        handler.removeCallbacksAndMessages(null)
        mediaPlaying = false
        runCatching { onMediaPlaybackChanged?.invoke(false) }
        try {
            networkRouteController.beforeBrowserClose()
            if (!browser.isClosed()) browser.close()
            closed = true
            stateHub.close()
        } catch (error: Throwable) {
            val nativeBrowserClosed = runCatching { browser.isClosed() }.getOrDefault(false)
            closed = nativeBrowserClosed
            closing = nativeBrowserClosed
            if (nativeBrowserClosed) stateHub.close()
            if (!nativeBrowserClosed) networkRouteController.onBrowserCloseFailed()
            throw error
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