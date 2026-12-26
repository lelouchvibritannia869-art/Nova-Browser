package com.nova.browser

import android.widget.Toast
import com.nova.browser.engine.*
import org.mozilla.geckoview.*
import java.io.File
import java.net.URLEncoder

/** Creates and navigates the isolated Gecko session. Runtime/session ownership remains on the Activity. */
internal fun IsolatedGeckoActivity.startGecko(port: Int?) {
    val activity = this
    if (runtimeStarted || closing) return
    if (guest && (port !in 1..65535 || !torReady || torService?.socksPort != port)) {
        fail("Guest Tor connection is no longer ready. Direct fallback is disabled.", retry = { stopTor(); startTor() })
        return
    }
    var ownedRuntime: GeckoRuntime? = null
    var createdSession: GeckoSession? = null
    var configFile: File? = null
    var profileDirectory: File? = null
    try {
        val saved = settings.read()
        val resources = geckoRuntimeOwner.create(
            guest = guest,
            torPort = port,
            secureDnsUrl = saved.secureDnsUrl,
            secureDnsEnabled = saved.secureDnsEnabled,
            secureDnsStrict = saved.secureDnsStrict,
            globalPrivacyControl = saved.globalPrivacyControl,
            fingerprintingProtection = saved.fingerprintingProtection
        )
        val created = resources.runtime
        ownedRuntime = created
        runtime = created
        profileDirectory = resources.profileDirectory
        configFile = resources.torConfigFile
        isolatedProfileDir = resources.profileDirectory
        torConfigFile = resources.torConfigFile
        val sessionSettings = GeckoSessionSettings.Builder().usePrivateMode(true)
            .useTrackingProtection(saved.trackingProtection)
            .contextId(if (guest) "nova-guest-ephemeral" else "nova-private-ephemeral").build()
        val next = GeckoSession(sessionSettings)
        createdSession = next
        next.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                pageLoading = true
                loadedPageUrl = url
                loadedPageGeneration += 1L
                agentEngineAdapter?.onPageStarted?.invoke(url)
                runOnUiThread {
                    findDialogPageInvalidation?.invoke()
                    address.setText(url)
                    status.text = if (guest) "Guest · Tor" else "Private · Direct"
                }
            }
            override fun onPageStop(session: GeckoSession, success: Boolean) {
                pageLoading = false
                val finishedUrl = loadedPageUrl
                if (success) agentEngineAdapter?.onPageFinished?.invoke(finishedUrl)
                else agentEngineAdapter?.onPageError?.invoke(finishedUrl)
            }
        }
        next.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                handleExternalResponse(response)
            }

            override fun onTitleChange(session: GeckoSession, title: String?) {
                val pageTitle = title ?: return
                if (pageTitle.startsWith(NovaHomePage.BEST_SCORE_TITLE_PREFIX)) {
                    pageTitle.removePrefix(NovaHomePage.BEST_SCORE_TITLE_PREFIX).toIntOrNull()
                        ?.takeIf { it in 0..1_000_000_000 }
                        ?.let { NovaHomePage.saveBestScore(activity, it) }
                }
            }
        }
        next.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest
            ): GeckoResult<AllowOrDeny>? {
                val blocked = if (!BrowserFirewallRuntimeState.isEnabled(activity)) {
                    false
                } else {
                    val firewallPolicy = firewallRules.policySnapshot()
                    BrowserFirewallPolicy.shouldBlock(request.uri, firewallPolicy.rules, firewallPolicy.available)
                }
                if (blocked) BrowserFirewallRuntimeState.recordCustomRuleBlock(activity)
                return GeckoResult.fromValue(if (blocked) AllowOrDeny.DENY else AllowOrDeny.ALLOW)
            }
        }
        GeckoPageReaderBridge.registerSession(next, pageReaderOwnerId)
        GeckoPageReaderBridge.ensureInstalled(created)
        next.open(created)
        web.setSession(next)
        session = next
        agentEngineAdapter = createAgentEngineAdapter(created, next)
        runtimeStarted = true
        GeckoFirewallBridge.registerSession(created, next, applicationContext, privateBrowsing = true) { ready ->
            runOnUiThread {
                if (closing || isFinishing || isDestroyed) return@runOnUiThread
                if (!ready) {
                    runtimeStarted = false
                    agentEngineAdapter = null
                    session = null
                    GeckoFirewallBridge.unregisterSession(next)
                    GeckoPageReaderBridge.cancelRequestsForOwner(pageReaderOwnerId)
                    GeckoPageReaderBridge.unregisterSession(next)
                    runCatching { web.releaseSession() }
                    runCatching { next.close() }
                    geckoRuntimeOwner.release(created, isolatedProfileDir, torConfigFile)
                    runtime = null
                    isolatedProfileDir = null
                    torConfigFile = null
                    fail("Nova Firewall could not initialise for this GeckoView session. Navigation is paused.", retry = {
                        if (guest) { stopTor(); startTor() } else startGecko(null)
                    })
                } else {
                    val initial = intent.getStringExtra(IsolatedGeckoActivity.EXTRA_INITIAL_URL).orEmpty().ifBlank { homeUrl() }
                    navigate(initial)
                }
            }
        }
    } catch (error: Throwable) {
        createdSession?.let {
            GeckoPageReaderBridge.cancelRequestsForOwner(pageReaderOwnerId)
            GeckoPageReaderBridge.unregisterSession(it)
            runCatching { it.close() }
        }
        runCatching { web.releaseSession() }
        session = null
        agentEngineAdapter = null
        runtimeStarted = false
        geckoRuntimeOwner.release(ownedRuntime, profileDirectory, configFile)
        if (runtime === ownedRuntime) runtime = null
        if (isolatedProfileDir === profileDirectory) isolatedProfileDir = null
        if (torConfigFile == configFile) torConfigFile = null
        fail(error.message ?: "GeckoView could not start.", retry = { if (guest) { stopTor(); startTor() } else startGecko(null) })
    }
}

internal fun IsolatedGeckoActivity.homeUrl(): String {
    val saved = settings.read()
    return if (saved.homePage.isBlank() || saved.homePage == "nova://home" || saved.homePage == "about:home")
        NovaHomePage.dataUri(saved.searchProvider, saved.homePageTheme, NovaHomePage.bestScore(this), NovaHomePage.isOffline(this)) else saved.homePage
}

internal fun IsolatedGeckoActivity.navigate(input: String) {
    val raw = input.trim()
    if (raw.isEmpty()) return
    if (guestTorSuspended) {
        runOnUiThread {
            Toast.makeText(this, "Guest Tor is unavailable. Direct fallback is disabled.", Toast.LENGTH_LONG).show()
        }
        return
    }
    val saved = settings.read()
    val generatedHome = NovaHomePage.dataUri(saved.searchProvider, saved.homePageTheme, NovaHomePage.bestScore(this), NovaHomePage.isOffline(this))
    val resolved = when {
        raw == "about:home" || raw == "nova://home" -> raw
        raw == generatedHome -> generatedHome
        else -> runCatching { NovaCore.resolveNavigation(raw) }.getOrNull() ?: return
    }
    val target = when {
        resolved.startsWith("SEARCH:") -> saved.searchProvider.template + URLEncoder.encode(resolved.removePrefix("SEARCH:"), "UTF-8")
        resolved == "about:home" || resolved == "nova://home" -> homeUrl()
        else -> resolved
    }
    // Exempt only Nova's generated local home document. Other data: URIs and
    // all non-public destinations remain subject to the fail-closed route policy.
    val isGeneratedHome = (saved.homePage.isBlank() || saved.homePage == "nova://home" || saved.homePage == "about:home") &&
        target == NovaHomePage.dataUri(saved.searchProvider, saved.homePageTheme, NovaHomePage.bestScore(this), NovaHomePage.isOffline(this))
    if (!isGeneratedHome && BrowserNetworkRoutingPolicy.blocksNonPublicDestination(route, target)) {
        Toast.makeText(this, "Local-device addresses are blocked in this mode.", Toast.LENGTH_LONG).show()
        return
    }
    address.setText(target)
    session?.loadUri(target)
}

