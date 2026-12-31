package com.nova.browser.engine

import android.net.Uri

import android.content.Context
import com.nova.browser.data.BrowserSettingsRepository
import com.nova.browser.data.FirewallRuleRepository
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

class GeckoBrowserEngine(
    context: Context,
    private val privateMode: Boolean = false,
    contextId: String? = null,
) : BrowserEngine {
    private val appContext = context.applicationContext
    private val firewallRuleRepository = FirewallRuleRepository(appContext)
    private val browserSettings = BrowserSettingsRepository(context).read()
    init { BrowserFirewallRuntimeState.initialize(context) }
    private val runtime = GeckoRuntime.getDefault(appContext).also { activeRuntime ->
        GeckoRuntimeSettingsConfigurator.apply(
            runtime = activeRuntime,
            secureDnsUrl = browserSettings.secureDnsUrl,
            secureDnsEnabled = browserSettings.secureDnsEnabled,
            secureDnsStrict = browserSettings.secureDnsStrict,
            globalPrivacyControl = browserSettings.globalPrivacyControl,
            fingerprintingProtection = browserSettings.fingerprintingProtection
        )
    }
    private val sessionSettings = GeckoSessionSettings.Builder().apply {
        usePrivateMode(privateMode)
        // Apply the saved Nova Shield preference to the engine itself. This enables
        // GeckoView's native tracker blocking; it is not a claim of comprehensive ad blocking.
        useTrackingProtection(browserSettings.trackingProtection)
        contextId?.let { contextId(it) }
    }.build()
    private var session = GeckoSession(sessionSettings)
    override val view = GeckoView(context)
    override val type = EngineType.GECKO
    private val stateHub = BrowserEngineStateHub(type)
    override val stateSnapshot: BrowserEngineState get() = stateHub.snapshot
    override fun observe(observer: BrowserEngineObserver): AutoCloseable = stateHub.observe(observer)
    override val supportsStopLoading: Boolean get() = true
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

    private val pageReaderOwnerId = UUID.randomUUID().toString()
    private val documentGenerationCounter = AtomicLong(0L)
    override val documentGeneration: Long get() = documentGenerationCounter.get()
    private var lastUrl: String? = null
    @Volatile private var pendingFirewallLoad: String? = null
    @Volatile private var firewallBridgeFailed = false
    private var desktopMode = false
    @Volatile private var mediaPlaying = false
    @Volatile private var closed = false
    @Volatile private var active = false
    @Volatile private var inPictureInPicture = false
    var onMediaPlaybackChanged: ((Boolean) -> Unit)? = null

    override fun isMediaPlaying(): Boolean = mediaPlaying
    var onExternalResponse: ((WebResponse) -> Unit)? = null
    override var onPageError: ((String?) -> Unit)? = null
    override var onPageStarted: ((String) -> Unit)? = null
    override var onPageFinished: ((String) -> Unit)? = null
    override var onTitleChanged: ((String) -> Unit)? = null
    override var onInternalNavigation: ((String) -> Boolean)? = null
    var onFilePrompt: ((FilePrompt) -> GeckoResult<PromptResponse>?)? = null
    var onCrashRecovered: (() -> Unit)? = null

    init {
        GeckoPageReaderBridge.registerSession(session, pageReaderOwnerId)
        try {
            GeckoPageReaderBridge.ensureInstalled(runtime)
            configureSession(session)
            GeckoFirewallBridge.registerSession(runtime, session, appContext, privateBrowsing = privateMode) { ready ->
                firewallBridgeFailed = !ready
                val pending = pendingFirewallLoad
                if (ready && pending != null && !closed) {
                    pendingFirewallLoad = null
                    session.loadUri(pending)
                } else if (!ready && pending != null) {
                    pendingFirewallLoad = null
                    stateHub.navigationFailed(pending, BrowserEngineError(
                        BrowserEngineErrorKind.POLICY, pending,
                        "Gecko firewall bridge failed to initialise", retryable = false
                    ))
                    onPageError?.invoke(pending)
                }
            }
            session.open(runtime)
            view.setSession(session)
        } catch (error: Throwable) {
            GeckoPageReaderBridge.cancelRequestsForOwner(pageReaderOwnerId)
            GeckoPageReaderBridge.unregisterSession(session)
            GeckoFirewallBridge.unregisterSession(session)
            runCatching { view.releaseSession() }
            runCatching { session.close() }
            throw error
        }
    }

    private fun configureSession(target: GeckoSession) {
        target.setMediaSessionDelegate(object : MediaSession.Delegate {
            override fun onPlay(session: GeckoSession, mediaSession: MediaSession) {
                mediaPlaying = true
                onMediaPlaybackChanged?.invoke(true)
            }

            override fun onPause(session: GeckoSession, mediaSession: MediaSession) {
                mediaPlaying = false
                onMediaPlaybackChanged?.invoke(false)
            }

            override fun onStop(session: GeckoSession, mediaSession: MediaSession) {
                mediaPlaying = false
                onMediaPlaybackChanged?.invoke(false)
            }

            override fun onDeactivated(session: GeckoSession, mediaSession: MediaSession) {
                mediaPlaying = false
                onMediaPlaybackChanged?.invoke(false)
            }
        })
        target.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                if (closed || title.isNullOrBlank()) return
                stateHub.titleChanged(title)
                onTitleChanged?.invoke(title)
            }

            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                val handler = onExternalResponse
                if (handler != null) handler(response) else response.body?.close()
            }

            override fun onCrash(session: GeckoSession) = recoverSession(session)

            override fun onKill(session: GeckoSession) = recoverSession(session)
        }
        target.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                publishCurrentUrl(url)
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                if (success) lastUrl?.takeIf { it.isNotBlank() }?.let {
                    stateHub.navigationFinished(it)
                    onPageFinished?.invoke(it)
                }
            }

            override fun onSessionStateChange(
                session: GeckoSession,
                sessionState: GeckoSession.SessionState
            ) {
                val index = sessionState.currentIndex
                if (index !in 0 until sessionState.size) return
                stateHub.historyChanged(index > 0, index < sessionState.size - 1)
                val url = sessionState[index].uri
                // Session-state changes also occur after navigation state updates. They are not
                // document-start events; publishing them as starts duplicates AI/history events.
                if (url.isNotBlank() && url != "about:blank") lastUrl = url
            }
        }
        target.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest
            ): GeckoResult<AllowOrDeny>? {
                if (request.uri == NOVA_QUICK_SETTINGS_URL) {
                    onInternalNavigation?.invoke(request.uri)
                    return GeckoResult.fromValue(AllowOrDeny.DENY)
                }
                // The WebExtension blocks subresources; this callback covers top-level loads.
                if (BrowserFirewallRuntimeState.isEnabled(appContext)) {
                    val firewallPolicy = firewallRuleRepository.policySnapshot()
                    if (BrowserFirewallPolicy.shouldBlock(request.uri, firewallPolicy.rules, firewallPolicy.available)) {
                        BrowserFirewallRuntimeState.recordCustomRuleBlock(appContext)
                        return GeckoResult.fromValue(AllowOrDeny.DENY)
                    }
                }
                return GeckoResult.fromValue(AllowOrDeny.ALLOW)
            }

            override fun onLoadError(
                session: GeckoSession,
                uri: String?,
                error: WebRequestError
            ): GeckoResult<String>? {
                stateHub.navigationFailed(uri, BrowserEngineError(
                    BrowserEngineErrorKind.NETWORK, uri, error.toString(), retryable = true
                ))
                onPageError?.invoke(uri)
                val errorHtml = """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Page unavailable</title><style>body{font:16px system-ui;max-width:38rem;margin:12vh auto;padding:0 1.5rem;color:#202124;background:#fff}h1{font-size:1.5rem}p{line-height:1.5;color:#5f6368}</style></head><body><h1>This page could not be loaded</h1><p>Check your connection or return to Nova and try the address again.</p></body></html>"""
                return GeckoResult.fromValue("data:text/html;charset=utf-8,${Uri.encode(errorHtml)}")
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                // GeckoView requires a newly-created, unopened session here. BrowserEngine
                // currently has no tab-owner callback that can attach such a session to a
                // distinct BrowserTab, so decline the popup instead of returning an already
                // opened session and corrupting the current view's lifecycle.
                return null
            }
        }
        applyDesktopMode(target)
        target.promptDelegate = object : GeckoSession.PromptDelegate {
            override fun onFilePrompt(
                session: GeckoSession,
                prompt: FilePrompt
            ): GeckoResult<PromptResponse>? {
                return onFilePrompt?.invoke(prompt)
                    ?: GeckoResult.fromValue(prompt.dismiss())
            }
        }
    }

    private fun publishCurrentUrl(url: String) {
        if (url.isBlank() || url == "about:blank") return
        lastUrl = url
        documentGenerationCounter.incrementAndGet()
        stateHub.navigationStarted(url)
        onPageStarted?.invoke(url)
    }

    private fun recoverSession(target: GeckoSession) {
        runCatching {
            target.open(runtime)
            if (target === session) view.setSession(target)
            lastUrl?.let { target.loadUri(it) }
            onCrashRecovered?.invoke()
        }.onFailure {
            stateHub.navigationFailed(lastUrl, BrowserEngineError(
                BrowserEngineErrorKind.PROCESS, lastUrl, it.message ?: "GeckoView session recovery failed", retryable = true
            ))
            onPageError?.invoke(lastUrl)
        }
    }

    override fun loadUrl(url: String) {
        lastUrl = url
        if (GeckoFirewallBridge.isReady(session)) {
            pendingFirewallLoad = null
            session.loadUri(url)
        } else if (firewallBridgeFailed) {
            stateHub.navigationFailed(url, BrowserEngineError(
                BrowserEngineErrorKind.POLICY, url, "Gecko firewall bridge is unavailable", retryable = false
            ))
            onPageError?.invoke(url)
        } else {
            pendingFirewallLoad = url
        }
    }

    override fun extractPageText(callback: (String?) -> Unit) {
        val requestedUrl = lastUrl.orEmpty()
        if (closed) callback(null) else GeckoPageReaderBridge.request(
            runtime, session, requestedUrl, pageReaderOwnerId,
            isStillCurrent = { !closed && active && lastUrl == requestedUrl },
            callback = callback
        )
    }

    override fun extractAgentPageContext(callback: (String?) -> Unit) {
        val requestedUrl = lastUrl.orEmpty()
        val requestedGeneration = documentGeneration
        if (closed || !active) callback(null) else GeckoPageReaderBridge.requestAgentPageContext(
            runtime, session, requestedUrl, pageReaderOwnerId,
            isStillCurrent = { !closed && active && lastUrl == requestedUrl && documentGeneration == requestedGeneration },
            callback = callback
        )
    }

    override fun performPageAction(
        action: BrowserPageAction,
        callback: (BrowserPageActionResult) -> Unit
    ): () -> Unit {
        val normalizedAction = action.normalized()
        val validation = BrowserPageActionValidator.validate(normalizedAction)
        if (validation != null) { callback(BrowserPageActionResult(false, validation)); return {} }
        if (closed || !active) {
            callback(BrowserPageActionResult(false, "The target page is not the active browser tab."))
            return {}
        }
        val requestedUrl = lastUrl.orEmpty()
        if (!requestedUrl.startsWith("https://") && !requestedUrl.startsWith("http://")) {
            callback(BrowserPageActionResult(false, "Page actions are available only on HTTP(S) pages."))
            return {}
        }
        return GeckoPageReaderBridge.requestAgentAction(
            runtime, session, requestedUrl, pageReaderOwnerId,
            isStillCurrent = { !closed && active && lastUrl == requestedUrl },
            action = normalizedAction
        ) { raw -> callback(BrowserPageActionScripts.parseResult(raw)) }
    }

    override fun goBack() = session.goBack()
    override fun goForward() = session.goForward()
    override fun reload() = session.reload()
    override fun stopLoading(): Boolean = if (closed) false else runCatching { session.stop(); true }.getOrDefault(false)

    override fun findInPage(query: String?, forward: Boolean, isNewSearch: Boolean, callback: (FindInPageResult?) -> Unit) {
        if (closed) {
            callback(null)
            return
        }
        val text = query?.trim().orEmpty()
        if (isNewSearch && text.isEmpty()) {
            callback(null)
            return
        }
        val finder = session.finder
        finder.displayFlags = GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL
        val flags = if (forward) GeckoSession.FINDER_FIND_FORWARD else GeckoSession.FINDER_FIND_BACKWARDS
        runCatching {
            finder.find(if (isNewSearch) text else null, flags).accept(
                { result -> callback(result?.let { FindInPageResult(it.current, it.total) }) },
                { callback(null) }
            )
        }.onFailure { callback(null) }
    }

    override fun clearFindInPage() {
        if (!closed) runCatching { session.finder.clear() }
    }

    private fun applyDesktopMode(target: GeckoSession) {
        target.settings.setUserAgentMode(
            if (desktopMode) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
            else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
        )
        target.settings.setViewportMode(
            if (desktopMode) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
            else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
        )
    }

    override fun setDesktopMode(enabled: Boolean) {
        desktopMode = enabled
        applyDesktopMode(session)
        session.reload()
    }

    override fun setActive(active: Boolean) {
        this.active = active
        session.setActive(active || inPictureInPicture)
    }

    override fun onPictureInPictureModeChanged(enabled: Boolean) {
        inPictureInPicture = enabled
        session.compositorController.onPipModeChanged(enabled)
        session.setActive(active || enabled)
    }

    override fun close() {
        if (closed) return
        mediaPlaying = false
        GeckoPageReaderBridge.cancelRequestsForOwner(pageReaderOwnerId)
        GeckoPageReaderBridge.unregisterSession(session)
        GeckoFirewallBridge.unregisterSession(session)
        runCatching { onMediaPlaybackChanged?.invoke(false) }
        // Always attempt to close the session even if detaching the view fails.
        runCatching { view.releaseSession() }
        try {
            session.close()
        } finally {
            closed = true
            stateHub.close()
        }
    }
}
