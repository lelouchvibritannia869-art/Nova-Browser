package com.nova.browser

import android.app.AlertDialog
import android.content.*
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import com.nova.browser.data.BrowserSettingsRepository
import com.nova.browser.ai.BrowserAgentRuntime
import com.nova.browser.ai.BrowserAgentRuntimeFactory
import com.nova.browser.ai.AiCredentialStore
import com.nova.browser.ai.AiProvider
import com.nova.browser.ai.AiProviderSettings
import com.nova.browser.ai.AiRequestCancellation
import com.nova.browser.ai.BrowserAgentActionResult
import com.nova.browser.ai.BrowserAgentCancellationSignal
import com.nova.browser.ai.BrowserAgentGateStatus
import com.nova.browser.ai.BrowserAgentStepGate
import com.nova.browser.ai.BrowserAgentDownloadUrlPolicy
import com.nova.browser.engine.*
import org.mozilla.geckoview.*
import org.torproject.jni.TorService
import java.io.File
import java.io.InputStream
import java.net.Proxy
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicBoolean
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.UUID

class IsolatedGeckoActivity : ComponentActivity() {
    companion object {
        const val EXTRA_MODE = "com.nova.browser.extra.ISOLATED_GECKO_MODE"
        const val EXTRA_INITIAL_URL = "com.nova.browser.extra.ISOLATED_GECKO_URL"
        private const val REQUEST_SAVE_ISOLATED_DOWNLOAD = 8417
        private const val MAX_ISOLATED_DOWNLOAD_BYTES = 250L * 1024L * 1024L
    }
    private lateinit var mode: TabMode
    private lateinit var settings: BrowserSettingsRepository
    private lateinit var address: EditText
    private lateinit var status: TextView
    private lateinit var web: GeckoView
    private val executor = Executors.newSingleThreadExecutor()
    private val agentExecutor = Executors.newSingleThreadExecutor()
    private val downloadExecutor = Executors.newSingleThreadExecutor()
    private var session: GeckoSession? = null
    private val pageReaderOwnerId = UUID.randomUUID().toString()
    private val agentTabId = UUID.randomUUID().toString()
    private var agentEngineAdapter: IsolatedGeckoAgentEngineAdapter? = null
    private var runtime: GeckoRuntime? = null
    private var isolatedProfileDir: File? = null
    private var torService: TorService? = null
    private var torConnection: ServiceConnection? = null
    private var torBound = false
    private var receiverRegistered = false
    private var torReady: Boolean
        get() = IsolatedGeckoProcessState.torReady
        set(value) { IsolatedGeckoProcessState.torReady = value }
    @Volatile private var closing = false
    @Volatile private var torBindingGeneration = 0L
    private var runtimeStarted = false
    @Volatile private var loadedPageUrl = ""
    @Volatile private var pageLoading = false
    @Volatile private var activeAgentRuntime: BrowserAgentRuntime? = null
    @Volatile private var activeAgentTaskId: String? = null
    @Volatile private var activeAgentPlanningCancellation: AiRequestCancellation? = null
    private val agentStateLock = Any()
    private var agentTaskGeneration = 0L
    private var agentProgressDialog: AlertDialog? = null
    private var pendingAgentDownload: PendingAgentDownload? = null
    private var pendingExport: PendingExport? = null

    private data class PendingAgentDownload(
        val url: String, val title: String, val cancellation: BrowserAgentCancellationSignal,
        val latch: CountDownLatch = CountDownLatch(1),
        val result: AtomicReference<BrowserAgentActionResult?> = AtomicReference(null),
        val body: AtomicReference<InputStream?> = AtomicReference(null),
        val tempFile: AtomicReference<File?> = AtomicReference(null),
        val active: AtomicBoolean = AtomicBoolean(true),
        val responseReceived: AtomicBoolean = AtomicBoolean(false),
        val navigationClaimed: AtomicBoolean = AtomicBoolean(false)
    ) {
        fun abandon() {
            active.set(false)
            runCatching { body.getAndSet(null)?.close() }
            runCatching { tempFile.getAndSet(null)?.delete() }
        }
    }
    private data class PendingExport(
        val file: File, val mimeType: String, val displayName: String,
        val waiter: PendingAgentDownload?, val onComplete: (Boolean) -> Unit
    )
    @Volatile private var loadedPageGeneration = 0L
    @Volatile private var activityResumed = false
    private val guest get() = mode == TabMode.GUEST
    private val route get() = if (guest) BrowserNetworkRoute.TOR else BrowserNetworkRoute.DIRECT

    private val torReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            torReady = intent.getStringExtra(TorService.EXTRA_STATUS) == TorService.STATUS_ON
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        mode = runCatching { TabMode.valueOf(intent.getStringExtra(EXTRA_MODE) ?: "PRIVATE") }
            .getOrDefault(TabMode.PRIVATE)
        if (mode != TabMode.PRIVATE && mode != TabMode.GUEST) { finish(); return }
        settings = BrowserSettingsRepository(this)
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
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK) }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun button(text: String, click: () -> Unit) = Button(this).apply {
            this.text = text; isAllCaps = false; setOnClickListener { click() }
        }
        bar.addView(button("‹") { session?.goBack() })
        bar.addView(button("↻") { session?.reload() })
        address = EditText(this).apply {
            hint = "Search or enter address"; setSingleLine(true)
            setTextColor(Color.WHITE); setHintTextColor(Color.LTGRAY)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_GO) { navigate(text.toString()); true } else false
            }
        }
        bar.addView(address, LinearLayout.LayoutParams(0, 48, 1f))
        bar.addView(button("Go") { navigate(address.text.toString()) })
        bar.addView(button("AI") { openAgentPrompt() })
        status = TextView(this).apply { setTextColor(Color.LTGRAY); textSize = 12f; text = if (guest) "Guest · Starting Tor" else "Private · Direct" }
        web = GeckoView(this)
        root.addView(bar); root.addView(status); root.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun startTor() {
        torBindingGeneration += 1
        ContextCompat.registerReceiver(this, torReceiver, IntentFilter(TorService.ACTION_STATUS), ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                val service = (binder as? TorService.LocalBinder)?.service
                if (service == null) { fail("Could not bind Guardian Project TorService.", retry = { stopTor(); startTor() }); return }
                torService = service
                val bindingGeneration = torBindingGeneration
                executor.execute {
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(150)
                    var port = 0
                    while (!closing && System.nanoTime() < deadline) {
                        if (torReady) { port = service.socksPort; if (port in 1..65535) break }
                        try { Thread.sleep(500) } catch (_: InterruptedException) { return@execute }
                    }
                    val verified = port in 1..65535 && !closing && TorProxyAvailability.verifiesTorExit(port, 20000)
                    runOnUiThread {
                        if (closing || isFinishing || isDestroyed || bindingGeneration != torBindingGeneration || torService !== service || !torReady) return@runOnUiThread
                        if (verified && service.socksPort == port) startGecko(port)
                        else fail("Tor could not establish a verified Tor exit.", retry = { stopTor(); startTor() })
                    }
                }
            }
            override fun onServiceDisconnected(name: ComponentName?) {
                torBindingGeneration += 1
                torService = null
                torReady = false
                if (guest && runtimeStarted && !closing) runOnUiThread {
                    status.text = "Guest · Tor connection lost"
                    Toast.makeText(this@IsolatedGeckoActivity, "Tor lost. Direct fallback is disabled.", Toast.LENGTH_LONG).show()
                }
            }
        }
        torConnection = connection
        torBound = runCatching { bindService(Intent(this, TorService::class.java), connection, Context.BIND_AUTO_CREATE) }.getOrDefault(false)
        if (!torBound) fail("Android could not start the embedded Tor daemon.", retry = { stopTor(); startTor() })
    }

    private fun startGecko(port: Int?) {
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
            val builder = GeckoRuntimeSettings.Builder()
            val profile = File(cacheDir, "nova-gecko-profile-${UUID.randomUUID()}")
            check(profile.mkdirs() || profile.isDirectory) { "Could not create an isolated Gecko profile." }
            profileDirectory = profile
            isolatedProfileDir = profile
            builder.arguments(arrayOf("-profile", profile.absolutePath))
            if (guest) {
                val socksPort = requireNotNull(port)
                val torConfig = File(cacheDir, "nova-guest-gecko-tor-${UUID.randomUUID()}.yaml")
                configFile = torConfig
                torConfig.writeText(GeckoTorRuntimeConfig.yaml(socksPort))
                check(torConfig.isFile && torConfig.length() > 0L) { "Guest Tor configuration is missing or empty." }
                builder.configFilePath(torConfig.absolutePath)
            } else builder.configFilePath("")
            val created = runtime ?: GeckoRuntime.create(applicationContext, builder.build())
            runtime = created
            ownedRuntime = created
            val saved = settings.read()
            if (guest) created.settings.setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_OFF)
            else {
                created.settings.setTrustedRecursiveResolverUri(saved.secureDnsUrl)
                created.settings.setTrustedRecursiveResolverMode(
                    if (!saved.secureDnsEnabled) GeckoRuntimeSettings.TRR_MODE_OFF
                    else if (saved.secureDnsStrict) GeckoRuntimeSettings.TRR_MODE_ONLY else GeckoRuntimeSettings.TRR_MODE_FIRST)
            }
            created.settings.setGlobalPrivacyControl(saved.globalPrivacyControl)
            created.settings.setFingerprintingProtection(guest || saved.fingerprintingProtection)
            created.settings.setFingerprintingProtectionPrivateBrowsing(true)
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
                    runOnUiThread { address.setText(url); status.text = if (guest) "Guest · Tor" else "Private · Direct" }
                }
                override fun onPageStop(session: GeckoSession, success: Boolean) {
                    pageLoading = false
                    val waiter = pendingAgentDownload
                    if (success && waiter != null && waiter.active.get() && waiter.navigationClaimed.get() &&
                        !waiter.responseReceived.get() && sameDownloadDestination(waiter.url, loadedPageUrl)) {
                        completeAgentDownload(waiter, BrowserAgentActionResult(false,
                            "Gecko rendered this URL as a page instead of returning a downloadable attachment. Inline page content cannot be exported by this agent action.",
                            mapOf("outcome" to "not_started")))
                    }
                }
            }
            next.navigationDelegate = object : GeckoSession.NavigationDelegate {
                override fun onLoadRequest(
                    session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest
                ): GeckoResult<AllowOrDeny>? {
                    val waiter = pendingAgentDownload
                    if (waiter != null && waiter.active.get()) {
                        if (sameDownloadDestination(waiter.url, request.uri) && waiter.navigationClaimed.compareAndSet(false, true))
                            return GeckoResult.fromValue(AllowOrDeny.ALLOW)
                        if (!sameDownloadDestination(waiter.url, request.uri)) {
                            completeAgentDownload(waiter, BrowserAgentActionResult(false,
                                "Nova blocked a download redirect before loading the new destination.", mapOf("outcome" to "unknown")))
                        }
                        return GeckoResult.fromValue(AllowOrDeny.DENY)
                    }
                    return GeckoResult.fromValue(AllowOrDeny.ALLOW)
                }
            }
            next.contentDelegate = object : GeckoSession.ContentDelegate {
                override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                    handleExternalResponse(response)
                }
            }
            GeckoPageReaderBridge.registerSession(next, pageReaderOwnerId)
            GeckoPageReaderBridge.ensureInstalled(created)
            next.open(created)
            web.setSession(next)
            session = next
            agentEngineAdapter = createAgentEngineAdapter(created, next)
            val initial = intent.getStringExtra(EXTRA_INITIAL_URL).orEmpty().ifBlank { homeUrl() }
            navigate(initial)
            runtimeStarted = true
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
            ownedRuntime?.let { runCatching { it.shutdown() } }
            if (runtime === ownedRuntime) runtime = null
            configFile?.delete()
            profileDirectory?.deleteRecursively()
            if (isolatedProfileDir === profileDirectory) isolatedProfileDir = null
            fail(error.message ?: "GeckoView could not start.", retry = { if (guest) { stopTor(); startTor() } else startGecko(null) })
        }
    }

    private fun homeUrl(): String {
        val saved = settings.read()
        return if (saved.homePage.isBlank() || saved.homePage == "nova://home" || saved.homePage == "about:home")
            NovaHomePage.dataUri(saved.searchProvider, saved.homePageTheme) else saved.homePage
    }

    private fun navigate(input: String) {
        val raw = input.trim()
        if (raw.isEmpty()) return
        val saved = settings.read()
        val generatedHome = NovaHomePage.dataUri(saved.searchProvider, saved.homePageTheme)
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
        if (BrowserNetworkRoutingPolicy.blocksLoopbackDestination(route, target)) {
            Toast.makeText(this, "Local-device addresses are blocked in this mode.", Toast.LENGTH_LONG).show()
            return
        }
        address.setText(target)
        session?.loadUri(target)
    }

    private fun fail(message: String, retry: (() -> Unit)? = null) {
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

    private fun stopTor() {
        torBindingGeneration += 1
        torReady = false
        torService = null
        torConnection?.let { if (torBound) runCatching { unbindService(it) } }
        torBound = false; torConnection = null
        if (receiverRegistered) {
            runCatching { unregisterReceiver(torReceiver) }
            receiverRegistered = false
        }
        runCatching { stopService(Intent(this, TorService::class.java)) }
    }

    private fun createAgentEngineAdapter(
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
        isNavigationAllowed = { url -> !BrowserNetworkRoutingPolicy.blocksLoopbackDestination(route, url) },
        documentGenerationProvider = { loadedPageGeneration }
    )

    private fun isAgentSessionAvailable(expectedSession: GeckoSession): Boolean {
        if (closing || !runtimeStarted || !activityResumed || session !== expectedSession) return false
        if (!guest) return true
        return torReady && torBound && torService?.socksPort?.let { it in 1..65535 } == true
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
            isNavigationAllowed = { url -> !BrowserNetworkRoutingPolicy.blocksLoopbackDestination(route, url) },
            downloadFile = { url, title, _, cancellation -> downloadThroughGecko(url, title, cancellation) },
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

    private fun openAgentPrompt() {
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
        providerSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                modelInput.setText(providers.getOrElse(position) { AiProvider.PERPLEXITY }.defaultModel)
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
                providerSettings.save(provider, modelInput.text.toString())
                val credentials = AiCredentialStore(this)
                if (credentials.hasKey(provider)) startAgentTask(prompt)
                else requestProviderKey(provider, prompt)
            }.show()
    }

    private fun requestProviderKey(provider: AiProvider, prompt: String) {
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

    private fun startAgentTask(prompt: String) {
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

    private fun showAgentProgress(message: String) {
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

    private fun cancelAgentTask() {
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
            pendingExport = null; export.file.delete(); export.waiter?.abandon()
            if (export.waiter != null && pendingAgentDownload === export.waiter)
                completeAgentDownload(export.waiter, BrowserAgentActionResult(false, "The download was cancelled before export.", mapOf("outcome" to "unknown")))
        }
        Toast.makeText(this, "AI task cancelled.", Toast.LENGTH_SHORT).show()
    }

    private fun isCurrentAgentTask(runtime: BrowserAgentRuntime, generation: Long): Boolean = synchronized(agentStateLock) {
        generation == agentTaskGeneration && activeAgentRuntime === runtime
    }

    private fun handleAgentGate(runtime: BrowserAgentRuntime, taskId: String, gate: BrowserAgentStepGate, generation: Long) {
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
                val action = gate.action?.description ?: "Run the next browser action"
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
            BrowserAgentGateStatus.COMPLETED -> finishAgent(gate.result?.message ?: "The requested browser task is complete.", runtime, generation)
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

    private fun finishAgent(message: String, owner: BrowserAgentRuntime? = null, generation: Long? = null) {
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

    private fun downloadThroughGecko(
        url: String,
        title: String,
        cancellation: BrowserAgentCancellationSignal
    ): BrowserAgentActionResult {
        BrowserAgentDownloadUrlPolicy.rejectionReason(url)?.let { return BrowserAgentActionResult(false, it) }
        val waiter = PendingAgentDownload(url, title.ifBlank { "Nova download" }, cancellation)
        runOnUiThread {
            val activeSession = session
            if (activeSession == null || !isAgentSessionAvailable(activeSession)) {
                waiter.result.set(BrowserAgentActionResult(false, "The isolated Gecko session or Tor route is unavailable."))
                waiter.latch.countDown()
            } else if (pageLoading) {
                waiter.result.set(BrowserAgentActionResult(false, "The current page is still loading. Wait for it to finish before starting an isolated download.", mapOf("outcome" to "not_started")))
                waiter.latch.countDown()
            } else if (pendingAgentDownload != null) {
                waiter.result.set(BrowserAgentActionResult(false, "Another isolated download is already waiting for export."))
                waiter.latch.countDown()
            } else {
                pendingAgentDownload = waiter
                web.isEnabled = false
                runCatching { activeSession.loadUri(url) }.onFailure { error ->
                    completeAgentDownload(waiter, BrowserAgentActionResult(false, error.message ?: "Gecko could not start the download.", mapOf("outcome" to "not_started")))
                }
            }
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(150)
        while (!waiter.latch.await(250, TimeUnit.MILLISECONDS)) {
            if (cancellation.isCancelled() || System.nanoTime() >= deadline) {
                waiter.abandon()
                runOnUiThread {
                    if (pendingAgentDownload === waiter) {
                        runCatching { session?.stop() }
                        pendingExport?.takeIf { it.waiter === waiter }?.let { export ->
                            pendingExport = null
                            export.file.delete()
                        }
                        pendingAgentDownload = null
                        web.isEnabled = true
                    }
                }
                return BrowserAgentActionResult(false, if (cancellation.isCancelled()) "The download was cancelled before export." else "The download did not finish before timeout. Check the page before retrying.", mapOf("outcome" to "unknown"))
            }
        }
        return waiter.result.get() ?: BrowserAgentActionResult(false, "Nova received no download result.", mapOf("outcome" to "unknown"))
    }

    private fun sameDownloadDestination(expectedUrl: String, actualUrl: String): Boolean {
        val expected = runCatching { URI(expectedUrl) }.getOrNull() ?: return false
        val actual = runCatching { URI(actualUrl) }.getOrNull() ?: return false
        fun effectivePort(uri: URI): Int = if (uri.port >= 0) uri.port else when (uri.scheme?.lowercase()) { "https" -> 443; "http" -> 80; else -> -1 }
        return expected.rawUserInfo == null && actual.rawUserInfo == null &&
            expected.scheme.equals(actual.scheme, true) && expected.host.equals(actual.host, true) &&
            effectivePort(expected) == effectivePort(actual) && expected.rawPath == actual.rawPath &&
            expected.rawQuery == actual.rawQuery
    }

    private fun handleExternalResponse(response: WebResponse) {
        val body = response.body ?: run {
            val waiter = pendingAgentDownload
            if (waiter != null && waiter.navigationClaimed.get() && sameDownloadDestination(waiter.url, response.uri.orEmpty()))
                completeAgentDownload(waiter, BrowserAgentActionResult(false, "The downloaded response had no readable body.", mapOf("outcome" to "unknown")))
            return
        }
        val responseUrl = response.uri.orEmpty()
        val mimeType = response.headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value
            ?.substringBefore(';')?.trim()?.takeIf { it.contains('/') } ?: "application/octet-stream"
        val waiter = pendingAgentDownload
        if (waiter != null) {
            if (!waiter.active.get() || pendingAgentDownload !== waiter || !waiter.navigationClaimed.get() ||
                !sameDownloadDestination(waiter.url, responseUrl)) { body.close(); return }
            waiter.responseReceived.set(true)
            waiter.body.set(body)
        }
        BrowserAgentDownloadUrlPolicy.rejectionReason(responseUrl)?.let { reason ->
            body.close()
            waiter?.let { completeAgentDownload(it, BrowserAgentActionResult(false, reason, mapOf("outcome" to "unknown"))) }
            if (waiter == null) runOnUiThread { Toast.makeText(this, reason, Toast.LENGTH_LONG).show() }
            return
        }
        val fallbackName = runCatching { URI(responseUrl).path.substringAfterLast('/').takeIf { it.isNotBlank() } }.getOrNull() ?: "download"
        val displayName = (waiter?.title?.takeIf { it.isNotBlank() } ?: fallbackName)
            .replace(Regex("[^A-Za-z0-9._-]"), "_").take(120).ifBlank { "download" }
        val folder = File(isolatedProfileDir ?: cacheDir, "downloads").apply { mkdirs() }
        val temp = File(folder, "${UUID.randomUUID()}-$displayName")
        waiter?.tempFile?.set(temp)
        downloadExecutor.execute {
            val copied = runCatching {
                require(waiter?.active?.get() != false) { "The download was cancelled." }
                body.use { input -> temp.outputStream().buffered().use { output ->
                    val buffer = ByteArray(8 * 1024)
                    var total = 0L
                    while (true) {
                        require(waiter?.active?.get() != false) { "The download was cancelled." }
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_ISOLATED_DOWNLOAD_BYTES) { "The file exceeds the isolated download limit." }
                        output.write(buffer, 0, count)
                    }
                } }
            }
            runOnUiThread {
                if (waiter != null && (!waiter.active.get() || pendingAgentDownload !== waiter)) { temp.delete(); return@runOnUiThread }
                if (closing || isFinishing || isDestroyed) {
                    temp.delete()
                    waiter?.let { completeAgentDownload(it, BrowserAgentActionResult(false, "The isolated session closed before the file could be exported.", mapOf("outcome" to "unknown"))) }
                } else if (copied.isFailure) {
                    temp.delete()
                    val reason = copied.exceptionOrNull()?.message ?: "The file could not be saved temporarily."
                    waiter?.let { completeAgentDownload(it, BrowserAgentActionResult(false, reason, mapOf("outcome" to "unknown"))) }
                    Toast.makeText(this, reason, Toast.LENGTH_LONG).show()
                } else {
                    if (waiter != null && (!waiter.active.get() || pendingAgentDownload !== waiter)) { temp.delete(); return@runOnUiThread }
                    promptExport(temp, mimeType, displayName, waiter) { saved ->
                        if (waiter != null) {
                            completeAgentDownload(waiter, if (saved && waiter.active.get()) BrowserAgentActionResult(true, "The file was exported through the isolated Gecko session.")
                                else BrowserAgentActionResult(false, "The file export was cancelled or the task was stopped. The temporary copy was discarded.", mapOf("outcome" to "unknown")))
                        } else if (saved) Toast.makeText(this, "File saved from the isolated browser.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun promptExport(file: File, mimeType: String, displayName: String, waiter: PendingAgentDownload? = null, onComplete: (Boolean) -> Unit) {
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

    private fun completeAgentDownload(waiter: PendingAgentDownload, result: BrowserAgentActionResult) {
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
        downloadExecutor.execute {
            val saved = runCatching {
                require(export.waiter?.active?.get() != false) { "The download was cancelled." }
                contentResolver.openOutputStream(destination)?.use { output -> export.file.inputStream().buffered().use { input ->
                    val buffer = ByteArray(8 * 1024); var total = 0L
                    while (true) {
                        require(export.waiter?.active?.get() != false) { "The download was cancelled." }
                        val count = input.read(buffer); if (count < 0) break
                        total += count; require(total <= MAX_ISOLATED_DOWNLOAD_BYTES) { "The file exceeds the isolated download limit." }
                        output.write(buffer, 0, count)
                    }
                } }
                    ?: throw IllegalStateException("The selected destination could not be opened.")
            }.isSuccess
            export.file.delete()
            if (!saved) runCatching { contentResolver.delete(destination, null, null) }
            runOnUiThread { export.onComplete(saved) }
        }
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
            GeckoPageReaderBridge.cancelRequestsForOwner(pageReaderOwnerId)
            GeckoPageReaderBridge.unregisterSession(currentSession)
            runCatching { currentSession.close() }
        }; session = null
        runCatching { runtime?.shutdown() }; runtime = null
        isolatedProfileDir?.let { runCatching { it.deleteRecursively() } }; isolatedProfileDir = null
        stopTor()
        if (receiverRegistered) runCatching { unregisterReceiver(torReceiver) }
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
