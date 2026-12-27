package com.nova.browser

import com.nova.browser.ai.BrowserAgentDownloadUrlPolicy

import android.app.AlertDialog
import android.content.*
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.os.Process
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
                onTorLost = { reason -> handleTorLoss(reason) },
                onFailure = { message -> fail(message, retry = { stopTor(); startTor() }) }
            )
        }
        cleanupStaleIsolatedArtifacts()
        buildUi()
        if (guest) startTor() else startGecko(null)
    }

    private fun cleanupStaleIsolatedArtifacts() {
        cacheDir.listFiles()?.filter {
            it.name.startsWith("nova-gecko-profile-") || it.name.startsWith("nova-guest-gecko-tor-")
        }?.forEach { runCatching { if (it.isDirectory) it.deleteRecursively() else it.delete() } }
    }

    private fun buildUi() {
        val layout = IsolatedGeckoToolbarUi(
            host = this,
            guest = guest,
            onBack = { session?.goBack() },
            onReload = { session?.reload() },
            onFind = ::showFindInPage,
            onNavigate = { input -> navigate(input) },
            onOpenAgent = { openAgentPrompt() }
        ).build()
        address = layout.address
        status = layout.status
        web = layout.web
        setContentView(layout.root)
    }

    private fun showFindInPage() {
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

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_SAVE_ISOLATED_DOWNLOAD) return
        handleDownloadActivityResult(resultCode, data)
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
        agentEngineAdapter = null
        runCatching { web.releaseSession() }
        session?.let { currentSession ->
            GeckoFirewallBridge.unregisterSession(currentSession)
            GeckoPageReaderBridge.cancelRequestsForOwner(pageReaderOwnerId)
            GeckoPageReaderBridge.unregisterSession(currentSession)
            runCatching { currentSession.close() }
        }; session = null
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
        if (isFinishing) Process.killProcess(Process.myPid())
    }
}