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
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import com.nova.browser.data.BrowserSettingsRepository
import com.nova.browser.ai.BrowserAgentRuntime
import com.nova.browser.ai.BrowserAgentRuntimeFactory
import com.nova.browser.engine.*
import org.mozilla.geckoview.*
import org.torproject.jni.TorService
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.UUID

class IsolatedGeckoActivity : ComponentActivity() {
    companion object {
        const val EXTRA_MODE = "com.nova.browser.extra.ISOLATED_GECKO_MODE"
        const val EXTRA_INITIAL_URL = "com.nova.browser.extra.ISOLATED_GECKO_URL"
    }
    private lateinit var mode: TabMode
    private lateinit var settings: BrowserSettingsRepository
    private lateinit var address: EditText
    private lateinit var status: TextView
    private lateinit var web: GeckoView
    private val executor = Executors.newSingleThreadExecutor()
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
    @Volatile private var loadedPageGeneration = 0L
    private var findDialogPageInvalidation: (() -> Unit)? = null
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
        buildUi()
        if (guest) startTor() else startGecko(null)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK) }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun button(text: String, click: () -> Unit) = Button(this).apply {
            this.text = text; isAllCaps = false; setOnClickListener { click() }
        }
        bar.addView(button("‹") { session?.goBack() })
        bar.addView(button("↻") { session?.reload() })
        bar.addView(button("Find") { showFindInPage() })
        address = EditText(this).apply {
            hint = "Search or enter address"; setSingleLine(true)
            setTextColor(Color.WHITE); setHintTextColor(Color.LTGRAY)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_GO) { navigate(text.toString()); true } else false
            }
        }
        bar.addView(address, LinearLayout.LayoutParams(0, 48, 1f))
        bar.addView(button("Go") { navigate(address.text.toString()) })
        status = TextView(this).apply { setTextColor(Color.LTGRAY); textSize = 12f; text = if (guest) "Guest · Starting Tor" else "Private · Direct" }
        web = GeckoView(this)
        root.addView(bar); root.addView(status); root.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun showFindInPage() {
        val activeSession = session ?: return
        val query = EditText(this).apply {
            hint = "Find on this page"
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        val count = TextView(this).apply {
            text = "Enter text to search"
            contentDescription = text
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(query)
            addView(count)
        }
        var generation = 0
        var pendingSearch: Runnable? = null
        var lastSubmittedQuery = ""
        var searchNeedsRestart = false
        var dialog: AlertDialog? = null
        fun updateCount(value: String) {
            count.text = value
            count.contentDescription = value
        }
        fun search(forward: Boolean, isNewSearch: Boolean) {
            val text = query.text.toString().trim()
            if (text.isEmpty()) {
                generation++
                lastSubmittedQuery = ""
                updateCount("Enter text to search")
                activeSession.finder.clear()
                return
            }
            lastSubmittedQuery = text
            val request = ++generation
            val pageGeneration = loadedPageGeneration
            val beginNewSearch = isNewSearch || searchNeedsRestart
            searchNeedsRestart = false
            val flags = if (forward) GeckoSession.FINDER_FIND_FORWARD else GeckoSession.FINDER_FIND_BACKWARDS
            activeSession.finder.displayFlags = GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL
            runCatching {
                activeSession.finder.find(if (beginNewSearch) text else null, flags).accept(
                    { result ->
                        runOnUiThread {
                            if (request != generation || pageGeneration != loadedPageGeneration || dialog?.isShowing != true ||
                                session !== activeSession || query.text.toString().trim() != text) return@runOnUiThread
                            updateCount(when {
                                result == null -> "Search unavailable"
                                result.total < 0 -> if (result.current == 0) "No matches" else "Match ${result.current} · total unavailable"
                                result.total == 0 -> "No matches"
                                else -> "${result.current.coerceAtLeast(1)} of ${result.total}"
                            })
                        }
                    },
                    {
                        runOnUiThread {
                            if (request == generation && pageGeneration == loadedPageGeneration && dialog?.isShowing == true) updateCount("Search unavailable")
                        }
                    }
                )
            }.onFailure { updateCount("Search unavailable") }
        }
        val pageInvalidation: () -> Unit = {
            generation++
            pendingSearch?.let(query::removeCallbacks)
            lastSubmittedQuery = ""
            searchNeedsRestart = query.text.isNotBlank()
            activeSession.finder.clear()
            updateCount("Page changed · search again")
        }
        findDialogPageInvalidation = pageInvalidation
        val created = AlertDialog.Builder(this)
            .setTitle("Find in page")
            .setView(content)
            .setNegativeButton("Previous", null)
            .setNeutralButton("Next", null)
            .setPositiveButton("Done", null)
            .create()
        dialog = created
        val watcher = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                pendingSearch?.let(query::removeCallbacks)
                val text = s?.toString().orEmpty()
                if (text.isBlank()) {
                    search(true, true)
                    return
                }
                val task = Runnable { search(true, true) }
                pendingSearch = task
                query.postDelayed(task, 220)
            }
        }
        created.setOnShowListener {
            created.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                pendingSearch?.let(query::removeCallbacks)
                search(false, query.text.toString().trim() != lastSubmittedQuery)
            }
            created.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                pendingSearch?.let(query::removeCallbacks)
                search(true, query.text.toString().trim() != lastSubmittedQuery)
            }
            query.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_GO) {
                    pendingSearch?.let(query::removeCallbacks)
                    search(true, true)
                    true
                } else false
            }
            query.addTextChangedListener(watcher)
            query.requestFocus()
        }
        created.setOnDismissListener {
            generation++
            pendingSearch?.let(query::removeCallbacks)
            query.removeTextChangedListener(watcher)
            activeSession.finder.clear()
            if (findDialogPageInvalidation === pageInvalidation) findDialogPageInvalidation = null
        }
        created.show()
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
                    loadedPageUrl = url
                    loadedPageGeneration += 1L
                    runOnUiThread {
                        findDialogPageInvalidation?.invoke()
                        address.setText(url)
                        status.text = if (guest) "Guest · Tor" else "Private · Direct"
                    }
                }
            }
            next.contentDelegate = object : GeckoSession.ContentDelegate {
                override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                    response.body?.close()
                    runOnUiThread { Toast.makeText(this@IsolatedGeckoActivity, "Downloads are disabled in isolated mode.", Toast.LENGTH_LONG).show() }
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

    /** Creates a no-UI agent runtime bound to this isolated session. Guest provider planning remains Tor-policy gated. */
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
            isNavigationAllowed = { url -> !BrowserNetworkRoutingPolicy.blocksLoopbackDestination(route, url) }
        )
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
        executor.shutdownNow()
        super.onDestroy()
        if (isFinishing) Process.killProcess(Process.myPid())
    }
}
