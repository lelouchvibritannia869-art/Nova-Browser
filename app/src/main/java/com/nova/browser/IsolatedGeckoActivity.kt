package com.nova.browser

import com.nova.browser.ai.BrowserAgentDownloadUrlPolicy

import android.app.AlertDialog
import android.content.*
import android.content.res.Configuration
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.*
import androidx.activity.ComponentActivity
import com.nova.browser.ai.AgentDownloadPayload
import com.nova.browser.ai.AiCredentialStore
import com.nova.browser.ai.AiProvider
import com.nova.browser.ai.AiProviderSettings
import com.nova.browser.ai.AiRequestCancellation
import com.nova.browser.ai.BrowserAgentActionResult
import com.nova.browser.ai.BrowserAgentCancellationSignal
import com.nova.browser.ai.BrowserAgentGateStatus
import com.nova.browser.ai.BrowserAgentRuntime
import com.nova.browser.ai.BrowserAgentRuntimeFactory
import com.nova.browser.ai.BrowserAgentStepGate
import com.nova.browser.ai.IsolatedAgentDownloadClient
import com.nova.browser.ai.PendingAgentDownload
import com.nova.browser.data.BrowserSettingsRepository
import com.nova.browser.data.FirewallRuleRepository
import com.nova.browser.engine.*
import java.io.File
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.mozilla.geckoview.*

class IsolatedGeckoActivity : ComponentActivity() {
    companion object {
        const val EXTRA_MODE = "com.nova.browser.extra.ISOLATED_GECKO_MODE"
        const val EXTRA_INITIAL_URL = "com.nova.browser.extra.ISOLATED_GECKO_URL"
        internal const val REQUEST_SAVE_ISOLATED_DOWNLOAD = 8417
        internal const val MAX_ISOLATED_DOWNLOAD_BYTES = IsolatedGeckoDownloadPolicy.MAX_DOWNLOAD_BYTES
    }
    internal lateinit var mode: TabMode
    internal lateinit var settings: BrowserSettingsRepository
    internal val firewallRules by lazy { FirewallRuleRepository(applicationContext) }
    internal lateinit var address: EditText
    internal lateinit var status: TextView
    internal lateinit var web: GeckoView
    internal val executor = Executors.newSingleThreadExecutor()
    internal var agentExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    internal var downloadExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    internal val executorStateLock = Any()
    internal var session: GeckoSession? = null
    internal val pageReaderOwnerId = UUID.randomUUID().toString()
    internal val agentTabId = UUID.randomUUID().toString()
    internal var agentEngineAdapter: IsolatedGeckoAgentEngineAdapter? = null
    internal var runtime: GeckoRuntime? = null
    internal val geckoRuntimeOwner by lazy { IsolatedGeckoRuntimeOwner(applicationContext, cacheDir) }
    internal var isolatedProfileDir: File? = null
    internal var torConfigFile: File? = null
    @Volatile internal var closing = false
    internal var torController: GuestTorServiceController? = null
    internal var guestTorRelay: GuestTorIsolationRelay? = null
    internal var guestTorNavigation: GuestTorSiteNavigationLifecycle? = null
    internal val isolatedDownloadClient by lazy {
        IsolatedAgentDownloadClient(
            isGuest = { guest },
            torSocksPort = { torService?.socksPort },
            isTorReady = { torReady },
            isTorBound = { torBound },
            storageDirectory = { isolatedProfileDir ?: cacheDir }
        )
    }
    internal val torService get() = torController?.service
    internal val torBound get() = torController?.isBound == true
    internal val torReady get() = torController?.isReady == true
    internal val guestTorIsolationState = GuestTorLifecycleCoordinator()
    @Volatile internal var guestLifecycleOwnerGeneration = 0L
    @Volatile internal var guestNetworkValidated = false
    internal var guestNetworkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile internal var guestRelayPreparing = false
    @Volatile internal var guestRelayPreparingGeneration: Long? = null
    internal var runtimeStarted = false
    @Volatile internal var loadedPageUrl = ""
    @Volatile internal var pageLoading = false
    @Volatile internal var activeAgentRuntime: BrowserAgentRuntime? = null
    @Volatile internal var activeAgentTaskId: String? = null
    @Volatile internal var activeAgentPlanningCancellation: AiRequestCancellation? = null
    internal val agentStateLock = Any()
    internal var agentTaskGeneration = 0L
    internal var agentProgressDialog: AlertDialog? = null
    internal var pendingAgentDownload: PendingAgentDownload? = null
    internal var pendingExport: PendingExport? = null

    internal data class PendingExport(
        val file: File, val mimeType: String, val displayName: String,
        val waiter: PendingAgentDownload?, val onComplete: (Boolean) -> Unit
    )
    @Volatile internal var loadedPageGeneration = 0L
    internal var findDialogPageInvalidation: (() -> Unit)? = null
    @Volatile internal var activityResumed = false
    internal val guest get() = mode == TabMode.GUEST
    internal val route get() = if (guest) BrowserNetworkRoute.TOR else BrowserNetworkRoute.DIRECT
    /** Guest browsing is suspended because Tor is unavailable. Fail-closed: never direct. */
    internal val guestTorSuspended get() = guest && guestTorIsolationState.torLost



    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        AutofillPageContext.clear(this)
        mode = runCatching { TabMode.valueOf(intent.getStringExtra(EXTRA_MODE) ?: "PRIVATE") }
            .getOrDefault(TabMode.PRIVATE)
        if (mode != TabMode.PRIVATE && mode != TabMode.GUEST) { finish(); return }
        settings = BrowserSettingsRepository(this)
        val guestNetworkMonitoringReady = !guest || registerGuestNetworkCallback()
        if (guest) {
            torController = GuestTorServiceController(
                context = this,
                worker = executor,
                isClosing = { closing },
                isRuntimeStarted = { runtimeStarted },
                onVerifiedReady = { verifiedExit ->
                    resetGuestTorStateAfterVerifiedRecovery(verifiedExit)
                    startGecko(verifiedExit.socksPort)
                },
                onTorLost = ::handleTorLoss,
                onFailure = { message -> fail(message, retry = { stopTor(); startTor() }) }
            )
        }
        cleanupStaleIsolatedArtifacts()
        buildUi()
        if (guest && !guestNetworkMonitoringReady) {
            fail("Android network monitoring could not be established. Guest Tor remains blocked.")
        } else if (guest && guestNetworkValidated) {
            startTor()
        } else if (guest) {
            fail("Waiting for a validated Android network. Guest Tor remains blocked.")
        } else {
            startGecko(null)
        }
    }

    internal fun cleanupStaleIsolatedArtifacts() {
        // This Activity shares :gecko_browser with other isolated-mode Activities.
        // Only crash leftovers from before this process started are safe to remove.
        IsolatedGeckoArtifactCleanup.cleanupOnce(cacheDir)
    }

    internal fun buildUi() {
        val layout = IsolatedGeckoToolbarUi(
            host = this,
            guest = guest,
            onBack = { session?.goBack() },
            onReload = { session?.reload() },
            onFind = ::showFindInPage,
            onNavigate = ::navigate,
            onOpenAgent = ::openAgentPrompt
        ).build()
        address = layout.address
        status = layout.status
        web = layout.web
        if (guest) status.setOnClickListener { showGuestTorControls() }
        setContentView(layout.root)
    }


    internal fun showGuestTorControls() {
        if (!guest || closing) return
        val snapshot = torController?.controlSnapshot
        val message = if (snapshot == null) {
            "Tor control status is not available. Guest browsing remains fail-closed."
        } else {
            "Bootstrap: ${snapshot.bootstrapSummary}\n" +
                "Circuits: ${snapshot.builtCircuits}/${snapshot.circuitCount} built\n" +
                "Active streams: ${snapshot.activeStreams}\n" +
                "Connected relays: ${snapshot.connectedRelays}\n\n" +
                "Tor may rate-limit fresh-circuit requests. Existing connections are not guaranteed to move immediately."
        }
        AlertDialog.Builder(this)
            .setTitle("Guest Tor status")
            .setMessage(message)
            .setPositiveButton("New Circuit") { _, _ ->
                val controllerForRequest = torController
                val relayForRequest = guestTorRelay
                val accepted = controllerForRequest?.requestNewCircuit { result ->
                    runOnUiThread {
                        val retired = closing || isFinishing || isDestroyed
                        if (retired || guestTorRelay !== relayForRequest) return@runOnUiThread
                        val message = if (result.isSuccess) "Requested fresh Tor circuits. Tor may rate-limit this request."
                            else "Tor rejected the new-circuit request."
                        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                    }
                } == true
                if (!accepted) Toast.makeText(this, "Tor control is unavailable.", Toast.LENGTH_LONG).show()
            }
            .setNeutralButton("New Identity") { _, _ ->
                val relayForRequest = guestTorRelay
                val accepted = torController?.requestNewIdentity(
                    onApplied = { check(relayForRequest?.rotateIdentity() == true) { "Guest Tor relay is not active." } },
                    onComplete = { result ->
                        runOnUiThread {
                            val retired = closing || isFinishing || isDestroyed
                            if (retired || guestTorRelay !== relayForRequest) return@runOnUiThread
                            val message = if (result.isSuccess) {
                                "New identity applied locally; old site streams were closed. Tor circuit changes may be delayed or rate-limited."
                            } else {
                                "New Identity did not complete. Check Tor status before continuing."
                            }
                            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                        }
                    },
                ) == true
                if (!accepted) Toast.makeText(this, "Tor control is unavailable.", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    internal fun showFindInPage() {
        val activeSession = session ?: return
        IsolatedGeckoFindInPageUi(
            host = this,
            currentPageGeneration = { loadedPageGeneration },
            isCurrentSession = { session === it },
            registerPageInvalidation = { findDialogPageInvalidation = it },
            clearPageInvalidation = { invalidation ->
                if (findDialogPageInvalidation === invalidation) findDialogPageInvalidation = null
            }
        ).show(activeSession)
    }

    /** Monitor default-network replacement/loss; Guest never keeps an old Tor route across it. */
    internal fun registerGuestNetworkCallback(): Boolean {
        if (!guest) return true
        if (guestNetworkCallback != null) return true
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val initialNetwork = connectivity.activeNetwork
        val initialCapabilities = initialNetwork?.let { connectivity.getNetworkCapabilities(it) }
        guestNetworkValidated = initialCapabilities?.let { capabilities ->
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } == true
        val owner = guestTorIsolationState.attachOwner()
        guestLifecycleOwnerGeneration = owner
        initialNetwork?.let { guestTorIsolationState.onDefaultNetworkAvailable(owner, it.toString()) }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (closing || !guestTorIsolationState.isOwnerCurrent(owner)) return
                val changed = guestTorIsolationState.onDefaultNetworkAvailable(owner, network.toString())
                val capabilities = connectivity.getNetworkCapabilities(network)
                guestNetworkValidated = capabilities?.let { current ->
                    current.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        current.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                } == true
                if ((changed || !guestNetworkValidated) &&
                    (torReady || runtimeStarted || torController?.isBound == true)
                ) {
                    handleTorLoss(if (changed) "Android default network changed" else "Android network is not validated")
                }
            }

            override fun onLost(network: Network) {
                if (closing || !guestTorIsolationState.isOwnerCurrent(owner)) return
                val lostCurrent = guestTorIsolationState.onDefaultNetworkLost(owner, network.toString())
                if (lostCurrent) guestNetworkValidated = false
                if (lostCurrent && (torReady || runtimeStarted || torController?.isBound == true)) {
                    handleTorLoss("Android default network was lost")
                }
            }

            override fun onUnavailable() {
                if (!closing && guestTorIsolationState.isOwnerCurrent(owner)) {
                    guestNetworkValidated = false
                    if (torReady || runtimeStarted || torController?.isBound == true) {
                        handleTorLoss("Android has no available default network")
                    }
                }
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                if (closing || !guestTorIsolationState.isOwnerCurrent(owner) ||
                    !guestTorIsolationState.isCurrentDefaultNetwork(owner, network.toString())
                ) return
                guestNetworkValidated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                if (!guestNetworkValidated && (torReady || runtimeStarted || torController?.isBound == true)) {
                    handleTorLoss("Android default network is no longer validated")
                }
            }
        }
        try {
            connectivity.registerDefaultNetworkCallback(callback)
            guestNetworkCallback = callback
            return true
        } catch (_: RuntimeException) {
            guestTorIsolationState.closeOwner(owner)
            guestLifecycleOwnerGeneration = 0L
            guestNetworkValidated = false
            return false
        }
    }

    internal fun unregisterGuestNetworkCallback() {
        val owner = guestLifecycleOwnerGeneration
        if (owner != 0L) guestTorIsolationState.closeOwner(owner)
        guestLifecycleOwnerGeneration = 0L
        guestNetworkValidated = false
        val callback = guestNetworkCallback
        guestNetworkCallback = null
        if (callback != null) {
            val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (connectivity != null) runCatching { connectivity.unregisterNetworkCallback(callback) }
        }
    }

    internal fun startTor() {
        if (closing) return
        if (guest && guestNetworkCallback == null && !registerGuestNetworkCallback()) {
            guestNetworkValidated = false
            fail("Android network monitoring could not be established. Guest Tor remains blocked.")
            return
        }
        val owner = guestLifecycleOwnerGeneration
        if (guest && (owner == 0L || !guestTorIsolationState.isOwnerCurrent(owner) || !guestNetworkValidated)) {
            fail("Android default network is not validated. Guest Tor cannot start or reconnect yet.")
            return
        }
        torController?.start() ?: fail("Guest Tor controller is unavailable.")
    }

    internal fun startGecko(port: Int?) {
        if (runtimeStarted || closing) return
        if (guest && (port !in 1..65535 || !torReady || torService?.socksPort != port)) {
            fail("Guest Tor connection is no longer ready. Direct fallback is disabled.", retry = { stopTor(); startTor() })
            return
        }
        if (!guest) {
            startGeckoInternal(port, null, null, null)
            return
        }
        val torPort = requireNotNull(port)
        val torGeneration = torController?.generation ?: run {
            fail("Guest Tor service generation is unavailable.")
            return
        }
        if (guestRelayPreparing && guestRelayPreparingGeneration == torGeneration) return
        guestRelayPreparing = true
        guestRelayPreparingGeneration = torGeneration
        try {
            executor.execute {
                var relay: GuestTorIsolationRelay? = null
                try {
                    val preparedRelay = GuestTorIsolationRelay(torPort) {
                        torReady && torBound && torService?.socksPort == torPort &&
                            torController?.generation == torGeneration && !guestTorIsolationState.torLost
                    }
                    relay = preparedRelay
                    val localPort = preparedRelay.start()
                    runOnUiThread {
                        if (guestRelayPreparingGeneration == torGeneration) {
                            guestRelayPreparing = false
                            guestRelayPreparingGeneration = null
                        }
                        if (closing || isFinishing || isDestroyed || !torReady ||
                            torService?.socksPort != torPort || torController?.generation != torGeneration
                        ) {
                            preparedRelay.invalidate()
                            return@runOnUiThread
                        }
                        startGeckoInternal(torPort, preparedRelay, localPort, torGeneration)
                    }
                } catch (error: Throwable) {
                    relay?.invalidate()
                    runOnUiThread {
                        if (guestRelayPreparingGeneration == torGeneration) {
                            guestRelayPreparing = false
                            guestRelayPreparingGeneration = null
                        }
                        if (!closing && !isFinishing && !isDestroyed &&
                            torController?.generation == torGeneration
                        ) {
                            fail(error.message ?: "Guest Tor RSA authentication could not be established.", retry = { stopTor(); startTor() })
                        }
                    }
                }
            }
        } catch (error: RuntimeException) {
            if (guestRelayPreparingGeneration == torGeneration) {
                guestRelayPreparing = false
                guestRelayPreparingGeneration = null
            }
            fail(error.message ?: "Guest Tor relay startup could not be scheduled.", retry = { stopTor(); startTor() })
        }
    }

    internal fun startGeckoInternal(
        port: Int?,
        preparedRelay: GuestTorIsolationRelay?,
        preparedRelayPort: Int?,
        expectedTorGeneration: Long?,
    ) {
        if (runtimeStarted || closing) {
            preparedRelay?.close()
            return
        }
        if (guest && (port !in 1..65535 || !torReady || torService?.socksPort != port ||
                torController?.generation != expectedTorGeneration)
        ) {
            preparedRelay?.invalidate()
            fail("Guest Tor connection is no longer ready. Direct fallback is disabled.", retry = { stopTor(); startTor() })
            return
        }
        var ownedRuntime: GeckoRuntime? = null
        var createdSession: GeckoSession? = null
        var configFile: File? = null
        var profileDirectory: File? = null
        var createdRelay: GuestTorIsolationRelay? = null
        try {
            val guestProxyPort = if (guest) {
                val relay = requireNotNull(preparedRelay) { "Guest Tor RSA relay was not prepared." }
                createdRelay = relay
                guestTorRelay = relay
                guestTorNavigation = GuestTorSiteNavigationLifecycle(
                    begin = relay::beginSiteNavigation,
                    commit = relay::commitSiteNavigation,
                    cancel = relay::cancelSiteNavigation,
                )
                requireNotNull(preparedRelayPort) { "Guest Tor proxy port is missing." }
            } else port
            val saved = settings.read()
            val resources = geckoRuntimeOwner.create(
                guest = guest,
                torPort = guestProxyPort,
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
            if (guest) {
                next.promptDelegate = object : GeckoSession.PromptDelegate {
                    override fun onAuthPrompt(
                        session: GeckoSession,
                        prompt: GeckoSession.PromptDelegate.AuthPrompt,
                    ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
                        val proxyFlag = GeckoSession.PromptDelegate.AuthPrompt.AuthOptions.Flags.PROXY
                        return if ((prompt.authOptions.flags and proxyFlag) == 0) {
                            null
                        } else {
                            val credentials = guestTorRelay?.clientCredentialsOrNull()
                            if (credentials == null) {
                                GeckoResult.fromValue(prompt.dismiss())
                            } else {
                                GeckoResult.fromValue(prompt.confirm(credentials.username, credentials.password))
                            }
                        }
                    }
                }
            }
            next.progressDelegate = object : GeckoSession.ProgressDelegate {
                override fun onPageStart(session: GeckoSession, url: String) {
                    if (guest) guestTorNavigation?.onPageStart(url)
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
                    if (guest) guestTorNavigation?.onPageStop(success)
                    pageLoading = false
                    val finishedUrl = loadedPageUrl
                    if (success) agentEngineAdapter?.onPageFinished?.invoke(finishedUrl)
                    else agentEngineAdapter?.onPageError?.invoke(finishedUrl)
                }
            }
            next.contentDelegate = object : GeckoSession.ContentDelegate {
                override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                    if (guest) guestTorNavigation?.onDownload(response.uri)
                    handleExternalResponse(response)
                }

                override fun onTitleChange(session: GeckoSession, title: String?) {
                    val pageTitle = title ?: return
                    if (pageTitle.startsWith(NovaHomePage.BEST_SCORE_TITLE_PREFIX)) {
                        pageTitle.removePrefix(NovaHomePage.BEST_SCORE_TITLE_PREFIX).toIntOrNull()
                            ?.takeIf { it in 0..1_000_000_000 }
                            ?.let { NovaHomePage.saveBestScore(this@IsolatedGeckoActivity, it) }
                    }
                }
            }
            next.navigationDelegate = object : GeckoSession.NavigationDelegate {
                override fun onLoadRequest(
                    session: GeckoSession,
                    request: GeckoSession.NavigationDelegate.LoadRequest
                ): GeckoResult<AllowOrDeny>? {
                    // A navigation callback must independently verify the live Tor route.
                    // UI suspension alone is not a network security boundary.
                    if (GuestTorRequestGate.shouldBlock(
                            guest = guest,
                            torReady = torReady,
                            torBound = torBound,
                            socksPort = torService?.socksPort ?: 0,
                            torLost = guestTorIsolationState.torLost
                        )
                    ) {
                        runOnUiThread { status.text = "Guest · Tor unavailable" }
                        return GeckoResult.fromValue(AllowOrDeny.DENY)
                    }
                    val blocked = if (!BrowserFirewallRuntimeState.isEnabled(this@IsolatedGeckoActivity)) {
                        false
                    } else {
                        val firewallPolicy = firewallRules.policySnapshot()
                        BrowserFirewallPolicy.shouldBlock(request.uri, firewallPolicy.rules, firewallPolicy.available)
                    }
                    if (blocked) {
                        BrowserFirewallRuntimeState.recordCustomRuleBlock(this@IsolatedGeckoActivity)
                        return GeckoResult.fromValue(AllowOrDeny.DENY)
                    }
                    if (guest) {
                        if (guestTorNavigation?.onLoadRequest(
                                request.uri,
                                request.isRedirect,
                                request.triggerUri,
                            ) != true
                        ) {
                            runOnUiThread { status.text = "Guest · Tor isolation unavailable" }
                            return GeckoResult.fromValue(AllowOrDeny.DENY)
                        }
                    }
                    return GeckoResult.fromValue(AllowOrDeny.ALLOW)
                }

                override fun onLocationChange(
                    session: GeckoSession,
                    url: String?,
                    perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
                    hasUserGesture: Boolean,
                ) {
                    if (guest) guestTorNavigation?.onLocationChange(url)
                }

                override fun onLoadError(
                    session: GeckoSession,
                    uri: String?,
                    error: WebRequestError,
                ): GeckoResult<String>? {
                    if (guest) guestTorNavigation?.onLoadError(uri)
                    return null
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
                        guestTorNavigation?.cancelAll()
                        guestTorNavigation = null
                        guestTorRelay?.invalidate()
                        guestTorRelay = null
                        geckoRuntimeOwner.release(created, isolatedProfileDir, torConfigFile)
                        runtime = null
                        isolatedProfileDir = null
                        torConfigFile = null
                        fail("Nova Firewall could not initialise for this GeckoView session. Navigation is paused.", retry = {
                            if (guest) { stopTor(); startTor() } else startGecko(null)
                        })
                    } else {
                        val initial = intent.getStringExtra(EXTRA_INITIAL_URL).orEmpty().ifBlank { homeUrl() }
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
            createdRelay?.invalidate()
            if (guestTorRelay === createdRelay) {
                guestTorNavigation?.cancelAll()
                guestTorNavigation = null
                guestTorRelay = null
            }
            geckoRuntimeOwner.release(ownedRuntime, profileDirectory, configFile)
            if (runtime === ownedRuntime) runtime = null
            if (isolatedProfileDir === profileDirectory) isolatedProfileDir = null
            if (torConfigFile == configFile) torConfigFile = null
            fail(error.message ?: "GeckoView could not start.", retry = { if (guest) { stopTor(); startTor() } else startGecko(null) })
        }
    }

    internal fun homeUrl(): String {
        val saved = settings.read()
        return if (saved.homePage.isBlank() || saved.homePage == "nova://home" || saved.homePage == "about:home")
            NovaHomePage.dataUri(saved.searchProvider, saved.homePageTheme, NovaHomePage.bestScore(this), NovaHomePage.isOffline(this)) else saved.homePage
    }

    internal fun navigate(input: String) {
        val raw = input.trim()
        if (raw.isEmpty()) return
        if (GuestTorRequestGate.shouldBlock(
                guest = guest,
                torReady = torReady,
                torBound = torBound,
                socksPort = torService?.socksPort ?: 0,
                torLost = guestTorIsolationState.torLost
            )
        ) {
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
        val isGeneratedHome = IsolatedGeckoHomeNavigationPolicy.isGeneratedHome(
            savedHomePage = saved.homePage,
            target = target,
            generatedHome = generatedHome
        )
        if (!isGeneratedHome && BrowserNetworkRoutingPolicy.blocksNonPublicDestination(route, target)) {
            Toast.makeText(this, "Local-device addresses are blocked in this mode.", Toast.LENGTH_LONG).show()
            return
        }
        address.setText(target)
        session?.loadUri(target)
    }

    internal fun fail(message: String, retry: (() -> Unit)? = null) {
        if (isFinishing || isDestroyed) return
        status.text = if (guest) "Guest · Tor unavailable" else "Private · Gecko unavailable"
        val retryAction = retry ?: { if (guest) { stopTor(); startTor() } else startGecko(null) }
        val title = if (guest) "Guest mode unavailable" else "Private mode unavailable"
        val safetyNote = if (guest) "\nNova will not open Guest pages through a direct connection." else "\nPrivate mode remains isolated and does not use Tor."
        AlertDialog.Builder(this).setTitle(title)
            .setMessage(message + safetyNote)
            .setPositiveButton("Retry") { _, _ -> retryAction() }
            .setNegativeButton("Close") { _, _ -> finish() }
            .setOnCancelListener { finish() }.show()
    }

    internal fun stopTor() {
        torController?.stop()
    }

    /**
     * Dedicated thread-safe Tor-loss handler for Guest mode.
     *
     * On unexpected Tor loss this immediately suspends Guest navigation and
     * network activity, deactivates the Gecko session, cancels in-flight Guest
     * network operations, prevents downloads and AI requests, and closes the
     * Guest runtime when safe suspension cannot be guaranteed. It never allows
     * a direct network fallback. Restoration requires a fresh Tor bootstrap and
     * IsTor=true verification.
     *
     * Must not be implemented by simply calling onDestroy() from a receiver.
     */
    internal fun handleTorLoss(reason: String) {
        if (!guestTorIsolationState.beginLoss(closing)) return
        // Stop accepting new SOCKS connections and tear down every existing site
        // stream before the Gecko session is suspended.
        guestRelayPreparing = false
        guestRelayPreparingGeneration = null
        guestTorNavigation?.cancelAll()
        guestTorNavigation = null
        guestTorRelay?.invalidate()
        guestTorRelay = null
        stopTor()

        runOnUiThread {
            status.text = "Guest · Tor lost"
            Toast.makeText(this@IsolatedGeckoActivity,
                "Tor connection lost ($reason). Direct fallback is disabled. Guest browsing suspended.",
                Toast.LENGTH_LONG).show()

            suspendGuestNavigationAndNetwork()
            cancelInFlightGuestNetworkOperations()

            // Deactivate the Gecko session and close the Guest runtime so no
            // network activity can continue over a non-Tor path.
            deactivateGeckoSession()
            closeGuestRuntimeIfUnsafe()

            // Offer an explicit recovery retry. Retry re-boots Tor, verifies
            // the SOCKS exit and IsTor=true, then restores Guest navigation
            // only after a genuinely verified recovery.
            fail("Tor connection was lost ($reason).", retry = { stopTor(); startTor() })
        }

        infoGuestTorLoss(reason)
    }

    internal fun infoGuestTorLoss(reason: String) {
        // No-op hook kept for future structured logging; intentionally does not
        // write secrets or credentials.
    }

    internal fun suspendGuestNavigationAndNetwork() {
        runOnUiThread {
            web.isEnabled = false
            address.isEnabled = false
        }
    }

    internal fun deactivateGeckoSession() {
        runOnUiThread {
            session?.let { s ->
                s.setActive(false)
            }
            runCatching { web.releaseSession() }
        }
    }

    /**
     * Cancels in-flight Guest network-dependent work without permanently
     * shutting down the executors the recovery path expects to reuse.
     *
     * - Cancels the active AI planning token and the active runtime task.
     * - Increments the agent task generation so stale callbacks are ignored.
     * - Abandons pending downloads and exports.
     * - Dismisses the active progress dialog and clears active-task state.
     * - Does NOT shut down [agentExecutor] / [downloadExecutor]; recovery
     *   recreates them only if they were shut down elsewhere.
     */
    internal fun cancelInFlightGuestNetworkOperations() {
        // Cancel the active AI task (planning token, runtime task, dialog,
        // state) and bump the generation to invalidate stale callbacks.
        cancelAgentTask()
        // Belt and suspenders: clear any remaining pending download/export.
        pendingAgentDownload?.let { it.abandon();
            runCatching { it.copyTask.getAndSet(null)?.cancel(true); it.networkCall.getAndSet(null)?.cancel() } }
        pendingAgentDownload = null
        pendingExport?.let { it.file.delete(); it.waiter?.abandon() }
        pendingExport = null
    }

    internal fun closeGuestRuntimeIfUnsafe() {
        // If the session could not be cleanly suspended, shut down the Guest
        // runtime to guarantee no traffic leaks outside Tor.
        runOnUiThread {
            session?.let { currentSession ->
                GeckoPageReaderBridge.cancelRequestsForOwner(pageReaderOwnerId)
                GeckoPageReaderBridge.unregisterSession(currentSession)
                runCatching { currentSession.close() }
            }; session = null
        }
        geckoRuntimeOwner.release(runtime, isolatedProfileDir, torConfigFile)
        runtime = null
        runtimeStarted = false
        isolatedProfileDir = null
        torConfigFile = null
        agentEngineAdapter = null
    }

    /**
     * Resets the Tor-loss fail-closed state only after a genuinely verified
     * Tor recovery. Restores Guest navigation and control state.
     *
     * Reset is gated on [guestTorIsolationState]
     * so a fresh start (not in loss) is a no-op and a previous failure cannot
     * be mistaken for a recovery. The enabled state of existing controls is
     * restored here only after verification succeeds; their appearance and
     * layout are unchanged.
     */
    internal fun resetGuestTorStateAfterVerifiedRecovery(verifiedExit: VerifiedGuestTorExit) {
        val wasInLoss = guestTorIsolationState.resetAfterVerifiedRecovery(verifiedExit)
        if (wasInLoss) {
            runOnUiThread {
                web.isEnabled = true
                address.isEnabled = true
                status.text = "Guest · Tor"
            }
            ensureExecutorsRunning()
        }
    }

    internal fun ensureExecutorsRunning() {
        synchronized(executorStateLock) {
            if (agentExecutor.isShutdown) agentExecutor = Executors.newSingleThreadExecutor()
            if (downloadExecutor.isShutdown) downloadExecutor = Executors.newSingleThreadExecutor()
        }
    }

    internal fun createAgentEngineAdapter(
        activeRuntime: GeckoRuntime,
        activeSession: GeckoSession
    ): IsolatedGeckoAgentEngineAdapter = IsolatedGeckoAgentEngineAdapter(
        view = web,
        runtime = activeRuntime,
        session = activeSession,
        ownerId = pageReaderOwnerId,
        mode = mode,
        currentUrl = { loadedPageUrl },
        isSessionAvailable = { isAgentSessionAvailable(activeSession) },
        isNavigationAllowed = { url -> !BrowserNetworkRoutingPolicy.blocksNonPublicDestination(route, url) },
        documentGenerationProvider = { loadedPageGeneration }
    )

    internal fun isAgentSessionAvailable(expectedSession: GeckoSession): Boolean {
        if (closing || !runtimeStarted || !activityResumed || session !== expectedSession) return false
        if (!guest) return true
        return !guestTorIsolationState.torLost && torReady && torBound && torService?.socksPort?.let { it in 1..65535 } == true
    }

    /** Creates an agent runtime bound to this isolated session; Guest provider requests use the live Tor SOCKS route. */
    internal fun createBrowserAgentRuntime(): BrowserAgentRuntime? {
        val adapter = agentEngineAdapter ?: return null
        if (!isAgentSessionAvailable(session ?: return null)) return null
        return BrowserAgentRuntimeFactory.create(
            context = this,
            tabId = agentTabId,
            mode = mode,
            engine = adapter,
            isCurrentTarget = { agentEngineAdapter === adapter && isAgentSessionAvailable(session ?: return@create false) },
            searchUrlForQuery = { query ->
                settings.read().searchProvider.template + URLEncoder.encode(query, "UTF-8")
            },
            isNavigationAllowed = { url -> !BrowserNetworkRoutingPolicy.blocksNonPublicDestination(route, url) },
            downloadFile = { url, title, _, cancellation -> downloadThroughIsolatedRoute(url, title, cancellation) },
            providerProxy = {
                if (!guest) null else {
                    val port = torService?.socksPort ?: 0
                    if (torReady && torBound && port in 1..65_535 && TorProxyAvailability.hasSocksHandshake(port, 1_000)) {
                        Proxy(Proxy.Type.SOCKS, InetSocketAddress(TorProxyAvailability.SOCKS_HOST, port))
                    } else null
                }
            }
        )
    }

    internal fun openAgentPrompt() {
        if (activeAgentRuntime != null) {
            Toast.makeText(this, "Finish or cancel the current AI task first.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!runtimeStarted || !isAgentSessionAvailable(session ?: return)) {
            Toast.makeText(this, if (guest) "Guest Tor is not ready. AI did not connect." else "Private browser is not ready.", Toast.LENGTH_LONG).show()
            return
        }
        val providerSettings = AiProviderSettings(this)
        val providers = AiProvider.values()
        val providerSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@IsolatedGeckoActivity, android.R.layout.simple_spinner_dropdown_item, providers.map { it.label })
            setSelection(providers.indexOf(providerSettings.provider()).coerceAtLeast(0))
        }
        val modelInput = EditText(this).apply {
            hint = "Model"
            setSingleLine(true)
            setText(providerSettings.model(providerSettings.provider()))
        }
        var providerSelectionInitialized = false
        providerSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                if (!providerSelectionInitialized) {
                    providerSelectionInitialized = true
                    return
                }
                val selected = providers.getOrElse(position) { AiProvider.PERPLEXITY }
                modelInput.setText(providerSettings.model(selected))
            }
        }
        val promptInput = EditText(this).apply {
            hint = "What should Nova do?"
            minLines = 3
            maxLines = 6
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 8, 24, 4)
            addView(providerSpinner)
            addView(modelInput)
            addView(promptInput)
        }
        AlertDialog.Builder(this)
            .setTitle("Nova AI · ${if (guest) "Guest over Tor" else "Private"}")
            .setMessage("Tasks start only when you press Start. Every browser action needs a separate approval in this mode.")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Start") { _, _ ->
                val prompt = promptInput.text.toString().trim().take(4_000)
                if (prompt.isBlank()) {
                    Toast.makeText(this, "Enter a browser task first.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val provider = providers.getOrElse(providerSpinner.selectedItemPosition) { providerSettings.provider() }
                if (!providerSettings.save(provider, modelInput.text.toString())) {
                    Toast.makeText(this, "Could not save AI provider settings.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val credentials = AiCredentialStore(this)
                if (credentials.hasKey(provider)) startAgentTask(prompt)
                else requestProviderKey(provider, prompt)
            }.show()
    }

    internal fun requestProviderKey(provider: AiProvider, prompt: String) {
        val keyInput = EditText(this).apply {
            hint = "${provider.label} API key"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Add ${provider.label} API key")
            .setView(keyInput)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save and start") { _, _ ->
                val key = keyInput.text.toString().trim().toCharArray()
                try {
                    if (key.size < 12) throw IllegalArgumentException("The API key looks too short.")
                    AiCredentialStore(this).saveKey(provider, key)
                    startAgentTask(prompt)
                } catch (error: Exception) {
                    Toast.makeText(this, error.message ?: "Could not save the provider key.", Toast.LENGTH_LONG).show()
                } finally { key.fill('\u0000') }
            }.show()
    }

    internal fun startAgentTask(prompt: String) {
        val generation = synchronized(agentStateLock) { ++agentTaskGeneration }
        val runtime = createBrowserAgentRuntime()
        if (runtime == null) {
            Toast.makeText(this, "The isolated browser or its protected route is no longer available.", Toast.LENGTH_LONG).show()
            return
        }
        val cancellation = AiRequestCancellation()
        synchronized(agentStateLock) {
            if (generation != agentTaskGeneration) return
            activeAgentRuntime = runtime
            activeAgentTaskId = null
            activeAgentPlanningCancellation = cancellation
        }
        showAgentProgress("Planning the requested task…")
        agentExecutor.execute {
            try {
                val task = runtime.startUserTask(prompt, cancellation = cancellation)
                val ownsTask = synchronized(agentStateLock) {
                    if (generation == agentTaskGeneration && activeAgentRuntime === runtime) { activeAgentTaskId = task.id; true } else false
                }
                if (!ownsTask) { runtime.cancelTask(task.id); return@execute }
                val gate = runtime.prepareNextStep(task.id)
                runOnUiThread { if (isCurrentAgentTask(runtime, generation)) handleAgentGate(runtime, task.id, gate, generation) }
            } catch (error: Exception) {
                runOnUiThread { finishAgent("Could not start the task: ${error.message ?: "AI planning failed."}", runtime, generation) }
            }
        }
    }

    internal fun showAgentProgress(message: String) {
        runOnUiThread {
            if (closing || isFinishing || isDestroyed) return@runOnUiThread
            agentProgressDialog?.dismiss()
            val dialog = AlertDialog.Builder(this)
                .setTitle("Nova AI")
                .setMessage(message)
                .setNegativeButton("Cancel") { _, _ -> cancelAgentTask() }
                .create()
            agentProgressDialog = dialog
            dialog.setOnCancelListener { cancelAgentTask() }
            dialog.show()
        }
    }

    internal fun cancelAgentTask() {
        synchronized(agentStateLock) { agentTaskGeneration += 1L }
        activeAgentPlanningCancellation?.cancel()
        val runtime = activeAgentRuntime
        val id = activeAgentTaskId
        if (runtime != null && !id.isNullOrBlank()) runtime.cancelTask(id)
        agentProgressDialog?.dismiss()
        agentProgressDialog = null
        activeAgentRuntime = null
        activeAgentTaskId = null
        activeAgentPlanningCancellation = null
        pendingAgentDownload?.let { waiter ->
            waiter.abandon(); runCatching { session?.stop() }
            completeAgentDownload(waiter, BrowserAgentActionResult(false, "The download was cancelled.", mapOf("outcome" to "unknown")))
        }
        pendingExport?.takeIf { it.waiter != null }?.let { export ->
            export.file.delete(); export.waiter?.abandon()
            if (export.waiter != null && pendingAgentDownload === export.waiter)
                completeAgentDownload(export.waiter, BrowserAgentActionResult(false, "The download was cancelled before export.", mapOf("outcome" to "unknown")))
        }
        Toast.makeText(this, "AI task cancelled.", Toast.LENGTH_SHORT).show()
    }

    internal fun isCurrentAgentTask(runtime: BrowserAgentRuntime, generation: Long): Boolean = synchronized(agentStateLock) {
        generation == agentTaskGeneration && activeAgentRuntime === runtime
    }

    internal fun handleAgentGate(runtime: BrowserAgentRuntime, taskId: String, gate: BrowserAgentStepGate, generation: Long) {
        if (!isCurrentAgentTask(runtime, generation)) return
        if (closing || isFinishing || isDestroyed) {
            runtime.cancelTask(taskId)
            finishAgent("The isolated session is closing.", runtime, generation)
            return
        }
        when (gate.status) {
            BrowserAgentGateStatus.NEEDS_CONFIRMATION -> {
                agentProgressDialog?.dismiss(); agentProgressDialog = null
                val token = gate.confirmationToken
                if (token.isNullOrBlank()) {
                    finishAgent("Nova rejected an approval without a valid token.", runtime, generation)
                    return
                }
                val completed = AtomicBoolean(false)
                val action = gate.action?.let { pending ->
                    buildString {
                        append(pending.type.name.replace('_', ' '))
                        pending.arguments.toSortedMap().forEach { (name, value) ->
                            append("\n").append(name).append(": ").append(value)
                        }
                        pending.description?.takeIf { it.isNotBlank() }?.let { append("\n\nReason: ").append(it.take(400)) }
                    }
                } ?: "Run the next browser action"
                AlertDialog.Builder(this)
                    .setTitle("Approve browser action?")
                    .setMessage("$action\n\nThis action is limited to the current ${mode.name.lowercase()} session.")
                    .setPositiveButton("Approve") { _, _ ->
                        if (completed.compareAndSet(false, true) && isCurrentAgentTask(runtime, generation)) {
                            showAgentProgress("Running the approved action…")
                            agentExecutor.execute {
                                val next = runtime.approveAndExecute(taskId, token)
                                runOnUiThread { if (isCurrentAgentTask(runtime, generation)) handleAgentGate(runtime, taskId, next, generation) }
                            }
                        }
                    }
                    .setNegativeButton("Reject") { _, _ ->
                        if (completed.compareAndSet(false, true) && isCurrentAgentTask(runtime, generation)) {
                            val stopped = runtime.rejectAndStop(taskId, token)
                            finishAgent(stopped.message ?: "Action rejected. The task stopped.", runtime, generation)
                        }
                    }
                    .setOnCancelListener {
                        if (completed.compareAndSet(false, true) && isCurrentAgentTask(runtime, generation)) {
                            runtime.rejectAndStop(taskId, token)
                            finishAgent("Approval cancelled. The task stopped.", runtime, generation)
                        }
                    }.show()
            }
            BrowserAgentGateStatus.ACTION_EXECUTED -> {
                val pageText = gate.result?.details?.get("untrustedPageText")?.take(8_000)
                val step = gate.task?.nextStepIndex ?: 0
                val total = gate.task?.steps?.size ?: 0
                val advance = {
                    if (isCurrentAgentTask(runtime, generation)) {
                        showAgentProgress("Completed $step of $total actions. Preparing the next step…")
                        agentExecutor.execute {
                            val next = runtime.prepareNextStep(taskId)
                            runOnUiThread { if (isCurrentAgentTask(runtime, generation)) handleAgentGate(runtime, taskId, next, generation) }
                        }
                    }
                }
                if (!pageText.isNullOrBlank()) {
                    val content = TextView(this).apply { text = pageText; setTextIsSelectable(true); setPadding(24, 16, 24, 16) }
                    AlertDialog.Builder(this).setTitle("Page text · Untrusted website content")
                        .setView(ScrollView(this).apply { addView(content) })
                        .setPositiveButton("Continue") { _, _ -> advance() }
                        .setOnCancelListener { finishAgent("The task was stopped while viewing page text.", runtime, generation) }.show()
                } else advance()
            }
            BrowserAgentGateStatus.COMPLETED -> {
                val message = gate.result?.message ?: "The requested browser task is complete."
                val pageText = gate.result?.details?.get("untrustedPageText")?.take(8_000)
                if (pageText.isNullOrBlank()) finishAgent(message, runtime, generation)
                else {
                    val content = TextView(this).apply { text = pageText; setTextIsSelectable(true); setPadding(24, 16, 24, 16) }
                    AlertDialog.Builder(this).setTitle("Page text · Untrusted website content")
                        .setView(ScrollView(this).apply { addView(content) })
                        .setPositiveButton("Done") { _, _ -> finishAgent(message, runtime, generation) }
                        .setOnCancelListener { finishAgent("The task was stopped while viewing page text.", runtime, generation) }.show()
                }
            }
            BrowserAgentGateStatus.FAILED -> {
                val result = gate.result
                if (result?.details?.get("outcome") == "not_started" && result.details["retryAllowed"] != "false") {
                    agentProgressDialog?.dismiss(); agentProgressDialog = null
                    AlertDialog.Builder(this).setTitle("Action did not start")
                        .setMessage("${gate.message ?: result.message}\n\nRetry this action once?")
                        .setPositiveButton("Retry once") { _, _ ->
                            if (isCurrentAgentTask(runtime, generation)) {
                                showAgentProgress("Retrying the action…")
                                agentExecutor.execute {
                                    val next = runtime.retryFailedAction(taskId)
                                    runOnUiThread { if (isCurrentAgentTask(runtime, generation)) handleAgentGate(runtime, taskId, next, generation) }
                                }
                            }
                        }.setNegativeButton("Stop") { _, _ -> finishAgent("The task was stopped after the failed action.", runtime, generation) }
                        .setOnCancelListener { finishAgent("The task was stopped after the failed action.", runtime, generation) }.show()
                } else finishAgent(gate.message ?: result?.message ?: "The task failed safely.", runtime, generation)
            }
            BrowserAgentGateStatus.CANCELLED -> finishAgent("The task was cancelled. No further actions will run.", runtime, generation)
            BrowserAgentGateStatus.INVALID_APPROVAL -> finishAgent("The approval expired or was invalid. No action was run.", runtime, generation)
            BrowserAgentGateStatus.ACTION_IN_PROGRESS -> finishAgent("Nova stopped because another action is still running.", runtime, generation)
            BrowserAgentGateStatus.NEEDS_CLARIFICATION -> finishAgent(gate.message ?: "Nova needs more information before continuing.", runtime, generation)
        }
    }

    internal fun finishAgent(message: String, owner: BrowserAgentRuntime? = null, generation: Long? = null) {
        synchronized(agentStateLock) {
            if (owner != null && (activeAgentRuntime !== owner || generation != agentTaskGeneration)) return
            if (owner != null) agentTaskGeneration += 1L
            agentProgressDialog?.dismiss(); agentProgressDialog = null
            activeAgentPlanningCancellation = null
            activeAgentRuntime = null
            activeAgentTaskId = null
        }
        if (!closing && !isFinishing && !isDestroyed) {
            status.text = if (guest) "Guest · Tor" else "Private · Direct"
            Toast.makeText(this, message.take(500), Toast.LENGTH_LONG).show()
        }
    }

    internal fun downloadThroughIsolatedRoute(
        url: String,
        title: String,
        cancellation: BrowserAgentCancellationSignal
    ): BrowserAgentActionResult {
        validateAgentDownloadUrl(url)?.let { return BrowserAgentActionResult(false, it, mapOf("outcome" to "not_started")) }
        val waiter = PendingAgentDownload(url, title.ifBlank { "Nova download" }, cancellation)
        val startLatch = CountDownLatch(1)
        runOnUiThread {
            val activeSession = session
            when {
                activeSession == null || !isAgentSessionAvailable(activeSession) -> {
                    waiter.result.set(BrowserAgentActionResult(false, "The isolated browser or its protected route is unavailable.", mapOf("outcome" to "not_started")))
                    waiter.latch.countDown()
                }
                pendingAgentDownload != null -> {
                    waiter.result.set(BrowserAgentActionResult(false, "Another isolated agent download is already active.", mapOf("outcome" to "not_started")))
                    waiter.latch.countDown()
                }
                cancellation.isCancelled() || !waiter.active.get() -> {
                    waiter.result.set(BrowserAgentActionResult(false, "The download was cancelled before it started.", mapOf("outcome" to "not_started")))
                    waiter.latch.countDown()
                }
                else -> {
                    pendingAgentDownload = waiter
                    web.isEnabled = false
                    try {
                        val future = downloadExecutor.submit {
                            try {
                                val payload = fetchAgentDownload(waiter)
                                runOnUiThread {
                                    if (!waiter.active.get() || pendingAgentDownload !== waiter) {
                                        payload.file.delete()
                                    } else if (closing || isFinishing || isDestroyed) {
                                        payload.file.delete()
                                        completeAgentDownload(waiter, BrowserAgentActionResult(false, "The isolated session closed before export.", mapOf("outcome" to "unknown")))
                                    } else {
                                        promptExport(payload.file, payload.mimeType, payload.displayName, waiter) { saved ->
                                            completeAgentDownload(waiter, if (saved && waiter.active.get())
                                                BrowserAgentActionResult(true, "The file was exported through the isolated download route.")
                                            else BrowserAgentActionResult(false, "The file export was cancelled or the task was stopped. The temporary copy was discarded.", mapOf("outcome" to "unknown")))
                                        }
                                    }
                                }
                            } catch (error: Exception) {
                                runOnUiThread {
                                    if (pendingAgentDownload === waiter) completeAgentDownload(waiter,
                                        BrowserAgentActionResult(false, error.message ?: "The isolated download failed safely.", mapOf("outcome" to "unknown")))
                                }
                            }
                        }
                        waiter.copyTask.set(future)
                        if (!waiter.active.get()) waiter.copyTask.getAndSet(null)?.cancel(true)
                    } catch (_: java.util.concurrent.RejectedExecutionException) {
                        completeAgentDownload(waiter, BrowserAgentActionResult(false, "Nova could not queue the isolated download.", mapOf("outcome" to "not_started")))
                    }
                }
            }
            startLatch.countDown()
        }
        if (!startLatch.await(10, TimeUnit.SECONDS)) {
            waiter.abandon()
            return BrowserAgentActionResult(false, "The isolated download could not be started in time.", mapOf("outcome" to "unknown"))
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(150)
        while (!waiter.latch.await(250, TimeUnit.MILLISECONDS)) {
            if (cancellation.isCancelled() || System.nanoTime() >= deadline) {
                waiter.abandon()
                runOnUiThread {
                    if (pendingAgentDownload === waiter) {
                        pendingAgentDownload = null
                        web.isEnabled = true
                    }
                    pendingExport?.takeIf { it.waiter === waiter }?.file?.delete()
                }
                return BrowserAgentActionResult(false,
                    if (cancellation.isCancelled()) "The isolated download was cancelled. Any unfinished transfer was stopped."
                    else "The isolated download timed out. Any unfinished transfer was stopped; check the selected destination before retrying.",
                    mapOf("outcome" to "unknown"))
            }
        }
        return waiter.result.get() ?: BrowserAgentActionResult(false, "Nova received no isolated download result.", mapOf("outcome" to "unknown"))
    }

    internal fun fetchAgentDownload(waiter: PendingAgentDownload): AgentDownloadPayload =
        isolatedDownloadClient.fetch(waiter)

    internal fun validateAgentDownloadUrl(value: String): String? = isolatedDownloadClient.validateUrl(value)

    internal fun handleExternalResponse(response: WebResponse) {
        val body = response.body ?: return
        if (pendingAgentDownload != null) {
            body.close()
            return
        }
        val responseUrl = response.uri.orEmpty()
        BrowserAgentDownloadUrlPolicy.rejectionReason(responseUrl)?.let { reason ->
            body.close()
            runOnUiThread { Toast.makeText(this, reason, Toast.LENGTH_LONG).show() }
            return
        }
        val mimeType = response.headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value
            ?.substringBefore(';')?.trim()?.takeIf { it.contains('/') } ?: "application/octet-stream"
        val fallbackName = runCatching { URI(responseUrl).path.substringAfterLast('/').takeIf { it.isNotBlank() } }.getOrNull() ?: "download"
        val displayName = IsolatedGeckoDownloadPolicy.sanitizeDisplayName(fallbackName)
        val folder = File(isolatedProfileDir ?: cacheDir, "downloads").apply { mkdirs() }
        val temp = File(folder, "${UUID.randomUUID()}-$displayName")
        downloadExecutor.execute {
            val copied = runCatching {
                body.use { input -> FileOutputStream(temp).buffered().use { output ->
                    val buffer = ByteArray(8 * 1024); var total = 0L
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw java.io.IOException("The download was interrupted.")
                        val count = input.read(buffer); if (count < 0) break
                        total += count
                        require(total <= MAX_ISOLATED_DOWNLOAD_BYTES) { "The file exceeds the isolated download limit (250 MB)." }
                        output.write(buffer, 0, count)
                    }
                } }
            }
            runOnUiThread {
                if (closing || isFinishing || isDestroyed) { temp.delete(); return@runOnUiThread }
                if (copied.isFailure) {
                    temp.delete()
                    Toast.makeText(this, copied.exceptionOrNull()?.message ?: "The file could not be saved temporarily.", Toast.LENGTH_LONG).show()
                } else promptExport(temp, mimeType, displayName) { saved ->
                    if (saved) Toast.makeText(this, "File saved from the isolated browser.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    internal fun promptExport(file: File, mimeType: String, displayName: String, waiter: PendingAgentDownload? = null, onComplete: (Boolean) -> Unit) {
        if (pendingExport != null) {
            file.delete()
            onComplete(false)
            return
        }
        if (waiter != null && (!waiter.active.get() || pendingAgentDownload !== waiter)) { file.delete(); onComplete(false); return }
        pendingExport = PendingExport(file, mimeType, displayName, waiter, onComplete)
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mimeType
            putExtra(Intent.EXTRA_TITLE, displayName)
        }
        runCatching { startActivityForResult(intent, REQUEST_SAVE_ISOLATED_DOWNLOAD) }.onFailure {
            pendingExport = null
            file.delete()
            onComplete(false)
            Toast.makeText(this, "Could not open the file-save dialog.", Toast.LENGTH_LONG).show()
        }
    }

    internal fun completeAgentDownload(waiter: PendingAgentDownload, result: BrowserAgentActionResult) {
        if (pendingAgentDownload === waiter) { pendingAgentDownload = null; web.isEnabled = true }
        if (!result.succeeded) waiter.abandon()
        waiter.result.set(result)
        waiter.latch.countDown()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_SAVE_ISOLATED_DOWNLOAD) return
        val export = pendingExport ?: return
        pendingExport = null
        if (export.waiter != null && (!export.waiter.active.get() || pendingAgentDownload !== export.waiter)) {
            export.file.delete(); return
        }
        val destination = if (resultCode == RESULT_OK) data?.data else null
        if (destination == null) {
            export.file.delete()
            export.onComplete(false)
            return
        }
        val transferFuture = downloadExecutor.submit {
            val saved = runCatching {
                require(export.waiter?.active?.get() != false && !Thread.currentThread().isInterrupted) { "The download was cancelled." }
                val outputStream = contentResolver.openOutputStream(destination)
                    ?: throw IllegalStateException("The selected destination could not be opened.")
                export.waiter?.exportOutput?.set(outputStream)
                if (export.waiter?.active?.get() == false || Thread.currentThread().isInterrupted) {
                    export.waiter?.exportOutput?.compareAndSet(outputStream, null)
                    outputStream.close()
                    throw IllegalStateException("The download was cancelled.")
                }
                try {
                    outputStream.use { output -> export.file.inputStream().buffered().use { input ->
                        val buffer = ByteArray(8 * 1024); var total = 0L
                        while (true) {
                            require(export.waiter?.active?.get() != false && !Thread.currentThread().isInterrupted) { "The download was cancelled." }
                            val count = input.read(buffer); if (count < 0) break
                            total += count; require(total <= MAX_ISOLATED_DOWNLOAD_BYTES) { "The file exceeds the isolated download limit." }
                            output.write(buffer, 0, count)
                        }
                    } }
                } finally { export.waiter?.exportOutput?.compareAndSet(outputStream, null) }
            }.isSuccess
            export.file.delete()
            if (!saved) runCatching { contentResolver.delete(destination, null, null) }
            runOnUiThread { export.onComplete(saved && export.waiter?.active?.get() != false) }
        }
        export.waiter?.exportTask?.set(transferFuture)
        if (export.waiter?.active?.get() == false) export.waiter.exportTask.getAndSet(null)?.cancel(true)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val currentAddress = address.text.toString()
        runCatching { web.releaseSession() }
        buildUi()
        address.setText(currentAddress)
        session?.let { currentSession ->
            web.setSession(currentSession)
            runtime?.let { currentRuntime -> agentEngineAdapter = createAgentEngineAdapter(currentRuntime, currentSession) }
        }
        status.text = when {
            guest && runtimeStarted -> "Guest · Tor"
            guest -> "Guest · Starting Tor"
            else -> "Private · Direct"
        }
    }

    override fun onPause() {
        activityResumed = false
        agentEngineAdapter = null
        session?.setActive(false)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        activityResumed = true
        session?.let { activeSession ->
            activeSession.setActive(true)
            runtime?.let { activeRuntime -> agentEngineAdapter = createAgentEngineAdapter(activeRuntime, activeSession) }
        }
    }

    override fun onDestroy() {
        closing = true
        unregisterGuestNetworkCallback()
        agentEngineAdapter = null
        runCatching { web.releaseSession() }
        session?.let { currentSession ->
            GeckoFirewallBridge.unregisterSession(currentSession)
            GeckoPageReaderBridge.cancelRequestsForOwner(pageReaderOwnerId)
            GeckoPageReaderBridge.unregisterSession(currentSession)
            runCatching { currentSession.close() }
        }; session = null
        guestTorNavigation?.cancelAll()
        guestTorNavigation = null
        guestTorRelay?.invalidate()
        guestTorRelay = null
        geckoRuntimeOwner.release(runtime, isolatedProfileDir, torConfigFile)
        runtime = null
        isolatedProfileDir = null
        torConfigFile = null
        torController?.close()
        torController = null
        activeAgentPlanningCancellation?.cancel()
        activeAgentTaskId?.let { activeAgentRuntime?.cancelTask(it) }
        pendingAgentDownload?.let { it.abandon(); completeAgentDownload(it, BrowserAgentActionResult(false, "The isolated session closed.", mapOf("outcome" to "unknown"))) }
        pendingExport?.let { it.waiter?.abandon(); it.file.delete(); runCatching { it.onComplete(false) } }; pendingExport = null
        agentProgressDialog?.dismiss(); agentProgressDialog = null
        agentExecutor.shutdownNow()
        downloadExecutor.shutdownNow()
        executor.shutdownNow()
        super.onDestroy()
    }
}
