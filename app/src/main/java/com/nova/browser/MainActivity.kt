package com.nova.browser

import android.app.AlertDialog
import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.app.DownloadManager
import android.app.KeyguardManager
import android.app.PictureInPictureParams
import android.content.ContentValues
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfRenderer
import android.speech.RecognizerIntent
import android.util.Base64
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.net.ConnectivityManager
import android.net.Network
import android.os.Bundle
import android.content.res.Configuration
import android.util.Rational
import android.os.Environment
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Filter.FilterResults
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.PopupWindow
import android.widget.Switch
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.appcompat.widget.PopupMenu
import com.nova.browser.data.Bookmark
import com.nova.browser.data.BookmarkRepository
import com.nova.browser.data.FirewallRuleRepository
import com.nova.browser.data.FirewallRuleAction
import com.nova.browser.data.ReadingListEntry
import com.nova.browser.data.ReadingListRepository
import com.nova.browser.data.BrowserSettingsRepository
import com.nova.browser.data.DownloadRecord
import com.nova.browser.data.DownloadRepository
import com.nova.browser.data.DownloadCancelResult
import com.nova.browser.data.NavigationHistoryPolicy
import com.nova.browser.data.NavigationHistoryRepository
import com.nova.browser.data.PasswordGenerator
import com.nova.browser.data.PasswordVaultRepository
import com.nova.browser.data.VaultCredential
import com.nova.browser.data.SearchProvider
import com.nova.browser.data.SupabaseAuthRepository
import com.nova.browser.data.SupabaseSyncRepository
import com.nova.browser.data.BrowserSyncSnapshotCodec
import com.nova.browser.data.RecoverableSyncCrypto
import com.nova.browser.data.SyncCredentialStore
import com.nova.browser.data.BrowserSyncScheduler
import com.nova.browser.data.BrowserSyncSignals
import com.nova.browser.ai.AiConversationRepository
import com.nova.browser.ai.AiFailureKind
import com.nova.browser.ai.AiProviderException
import com.nova.browser.ai.AiCredentialStore
import com.nova.browser.ai.AiMessage
import com.nova.browser.ai.AiProvider
import com.nova.browser.ai.AiProviderClient
import com.nova.browser.ai.AiRequestCancellation
import com.nova.browser.ai.AiProviderSettings
import com.nova.browser.ai.AiImageGenerator
import com.nova.browser.ai.AiAttachment
import com.nova.browser.ai.AiPersistentMemoryRepository
import com.nova.browser.ai.AiProviderModelDiscovery
import com.nova.browser.ai.BrowserAgentTaskStatus
import com.nova.browser.ai.BrowserAgentRequestIntent
import com.nova.browser.ai.BrowserAgentRuntime
import com.nova.browser.ai.BrowserAgentRuntimeFactory
import com.nova.browser.ai.BrowserAgentGateStatus
import com.nova.browser.ai.BrowserAgentStepGate
import com.nova.browser.ai.NormalBrowserAgentPermission
import com.nova.browser.data.NewsFeedRepository
import com.nova.browser.data.TabRepository
import com.nova.browser.engine.BrowserTab
import com.nova.browser.engine.BrowserTabManager
import com.nova.browser.engine.BrowserEngine
import com.nova.browser.engine.CefriumBrowserEngine
import com.nova.browser.engine.BrowserNetworkRoute
import com.nova.browser.engine.BrowserNetworkRoutingPolicy
import com.nova.browser.engine.BrowserFirewallRuntimeState
import com.nova.browser.engine.BrowserEngineEvictionPolicy
import com.nova.browser.engine.SplitViewPolicy
import com.nova.browser.engine.EngineSelectionPolicy
import com.nova.browser.engine.EngineType
import com.nova.browser.engine.EphemeralContextRegistry
import com.nova.browser.engine.GeckoBrowserEngine
import com.nova.browser.engine.MemoryBudgetPolicy
import com.nova.browser.engine.PictureInPicturePolicy
import com.nova.browser.engine.TabMode
import com.nova.browser.engine.NOVA_QUICK_SETTINGS_URL
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import org.mozilla.geckoview.WebResponse
import java.net.URI
import java.net.URLEncoder
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicBoolean

private fun formatAgentActionForConfirmation(
    action: com.nova.browser.ai.BrowserAgentAction,
    currentPageUrl: String
): String = buildString {
    append("Current page: ").append(currentPageUrl.take(1_200)).append("\n")
    append("Action: ").append(action.type.name).append("\n")
    append(action.description.take(500))
    action.arguments.toSortedMap().forEach { (key, value) ->
        append("\n").append(key).append(": ").append(value.take(2_000))
    }
    if (action.type.name == "CLICK") {
        append("\n\nImportant: this click may run website code, including submitting data or changing your account. Review the exact target before allowing it.")
    }
    if (action.type.name == "SUBMIT_FORM") {
        append("\n\nImportant: submitting this form sends its entered values to the website and may create an account change, order, or other side effect. Review the form before allowing it.")
    }
    if (action.type.name == "DOWNLOAD_FILE") {
        append("\n\nImportant: Android Download Manager performs a direct GET request and may follow HTTP redirects. Verify the source and destination before allowing this download.")
    }
}

private fun isExplicitBrowserAgentRequest(prompt: String): Boolean = BrowserAgentRequestIntent.isExplicit(prompt)

private object AiConversationGenerationRegistry {
    val generations = ConcurrentHashMap<String, AtomicLong>()
    val inFlightTabs = ConcurrentHashMap.newKeySet<String>()
    fun generation(tabId: String): Long = generations.computeIfAbsent(tabId) { AtomicLong(0L) }.get()
    fun invalidate(tabId: String): Long = generations.computeIfAbsent(tabId) { AtomicLong(0L) }.incrementAndGet()
}

class MainActivity : ComponentActivity() {
    private data class PageSummaryRequest(val tabId: String, val engine: BrowserEngine, val url: String)
    private data class PendingGeckoFilePrompt(
        val tabId: String,
        val engine: GeckoBrowserEngine,
        val prompt: FilePrompt,
        val result: GeckoResult<PromptResponse>
    )
    @Volatile private var pendingPageSummaryRequest: PageSummaryRequest? = null
    private var pendingBrowserSyncRefresh = false
    private lateinit var browser: BrowserEngine
    private lateinit var history: NavigationHistoryRepository
    private lateinit var bookmarks: BookmarkRepository
    private lateinit var readingList: ReadingListRepository
    private lateinit var settings: BrowserSettingsRepository
    private lateinit var downloads: DownloadRepository
    private lateinit var passwordVault: PasswordVaultRepository
    private lateinit var accountAuth: SupabaseAuthRepository
    private lateinit var syncRepository: SupabaseSyncRepository
    private lateinit var syncCodec: BrowserSyncSnapshotCodec
    private lateinit var aiConversations: AiConversationRepository
    private var vaultDialog: AlertDialog? = null
    private lateinit var vaultAuthLauncher: ActivityResultLauncher<Intent>
    private lateinit var tabRepository: TabRepository
    private lateinit var tabManager: BrowserTabManager
    private val engines = linkedMapOf<String, BrowserEngine>()
    private val invalidatedEngineIds = mutableSetOf<String>()
    private val pageGenerations = mutableMapOf<String, Long>()
    private var findDialogPageInvalidation: (() -> Unit)? = null
    private val activeAiRequests = java.util.concurrent.ConcurrentHashMap<String, AiRequestCancellation>()
    private val activeBrowserAgentCancellations = java.util.concurrent.ConcurrentHashMap<String, () -> Unit>()
    private val aiTemporaryChatTabs = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private lateinit var browserContainer: FrameLayout
    private lateinit var browserChrome: LinearLayout
    private lateinit var addressBar: LinearLayout
    private lateinit var address: AutoCompleteTextView
    private lateinit var suggestionsAdapter: ArrayAdapter<String>
    private lateinit var currentAddressSuggestions: List<String>
    private lateinit var status: TextView
    private lateinit var tabButton: Button
    private lateinit var compactTabStrip: android.widget.HorizontalScrollView
    private lateinit var compactTabStripContent: LinearLayout
    private lateinit var providerButton: Button
    private lateinit var filePicker: ActivityResultLauncher<Array<String>>
    private lateinit var aiAttachmentPicker: ActivityResultLauncher<Array<String>>
    private lateinit var aiVoiceLauncher: ActivityResultLauncher<Intent>
    private val pendingAiAttachments = mutableListOf<AiAttachment>()
    @Volatile private var activeAiAttachmentSessionId: String? = null
    @Volatile private var pendingAiAttachmentRequestSessionId: String? = null
    private var activeAiComposerInput: EditText? = null
    private var activeAiAttachmentStatus: TextView? = null
    private lateinit var folderPicker: ActivityResultLauncher<Uri?>
    private var pendingFilePrompt: PendingGeckoFilePrompt? = null
    private val downloadExecutor = Executors.newSingleThreadExecutor()
    private val agentDownloadExecutor = Executors.newSingleThreadExecutor()
    private val accountExecutor = Executors.newSingleThreadExecutor()
    private val aiExecutor = Executors.newSingleThreadExecutor()
    private val aiImageExecutor = Executors.newSingleThreadExecutor()
    private val newsExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var activeAiImageRequest: AiRequestCancellation? = null
    private var ephemeralMemoryWarningShown = false
    private fun aiGeneration(tabId: String): Long = AiConversationGenerationRegistry.generation(tabId)
    private var memoryPressure = false
    private var isolatedModeLaunched = false
    private var desktopMode = false
    private var activeWorkspace = "Default"
    private var currentUrl = NOVA_HOME_URL
    private var splitSecondaryTabId: String? = null
    private var homeConnectivityManager: ConnectivityManager? = null
    private var homeConnectivityCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        currentAddressSuggestions = emptyList()
        filePicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { completeFilePrompt(it) }
        aiAttachmentPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            val requestSessionId = pendingAiAttachmentRequestSessionId
            pendingAiAttachmentRequestSessionId = null
            if (requestSessionId != null) aiExecutor.execute {
                val items = prepareAiAttachments(uris)
                runOnUiThread {
                    if (requestSessionId != activeAiAttachmentSessionId) return@runOnUiThread
                    var used = pendingAiAttachments.sumOf { it.base64Data.length }
                    items.forEach { item -> if (pendingAiAttachments.size < 8 && used + item.base64Data.length <= 12 * 1024 * 1024) { pendingAiAttachments += item; used += item.base64Data.length } }
                    activeAiAttachmentStatus?.text = if (pendingAiAttachments.isEmpty()) "No attachments" else "${pendingAiAttachments.size} attachment(s) ready"
                }
            }
        }
        aiVoiceLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == android.app.Activity.RESULT_OK) result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { spoken ->
                activeAiComposerInput?.let { input -> input.setText(listOf(input.text.toString().trim(), spoken).filter { it.isNotBlank() }.joinToString(" ")); input.setSelection(input.text.length) }
            }
        }
        folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { completeFolderPrompt(it) }
        vaultAuthLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == android.app.Activity.RESULT_OK) showPasswordVaultContents()
            else passwordVault.lock()
        }
        history = NavigationHistoryRepository(this)
        bookmarks = BookmarkRepository(this)
        readingList = ReadingListRepository(this)
        settings = BrowserSettingsRepository(this)
        downloads = DownloadRepository(this)
        passwordVault = PasswordVaultRepository(this)
        accountAuth = SupabaseAuthRepository(this)
        syncRepository = SupabaseSyncRepository(this)
        syncCodec = BrowserSyncSnapshotCodec(this)
        aiConversations = AiConversationRepository(this)
        BrowserSyncScheduler.ensureScheduled(this)
        tabRepository = TabRepository(this)
        registerBrowserSyncReceiver()
        EphemeralContextRegistry.acquire(this)
        window.statusBarColor = Color.rgb(16, 16, 16)
        window.navigationBarColor = Color.BLACK
        buildBrowserUi()
        restoreOrCreateTabs()
        registerHomeConnectivityCallback()
    }

    private fun registerHomeConnectivityCallback() {
        if (homeConnectivityCallback != null) return
        val manager = getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = dispatchHomeConnectivity()
            override fun onLost(network: Network) = dispatchHomeConnectivity()
            override fun onCapabilitiesChanged(network: Network, capabilities: android.net.NetworkCapabilities) = dispatchHomeConnectivity()
        }
        runCatching { manager.registerDefaultNetworkCallback(callback) }.onSuccess {
            homeConnectivityManager = manager
            homeConnectivityCallback = callback
        }
    }

    private fun dispatchHomeConnectivity() {
        if (!::tabManager.isInitialized) return
        runOnUiThread {
            val online = !NovaHomePage.isOffline(this)
            engines.forEach { (tabId, engine) ->
                if (tabManager.find(tabId)?.url == NOVA_HOME_URL) engine.updateNativeConnectivity(online)
            }
        }
    }

    private fun unregisterHomeConnectivityCallback() {
        val manager = homeConnectivityManager
        val callback = homeConnectivityCallback
        if (manager != null && callback != null) runCatching { manager.unregisterNetworkCallback(callback) }
        homeConnectivityManager = null
        homeConnectivityCallback = null
    }

    private fun buildBrowserUi() {
        val lightTheme = settings.read().homePageTheme.name == "LIGHT"
        val pageBackground = if (lightTheme) Color.rgb(245, 246, 248) else Color.rgb(16, 17, 20)
        val surface = if (lightTheme) Color.WHITE else Color.rgb(31, 32, 38)
        val foreground = if (lightTheme) Color.rgb(32, 33, 36) else Color.WHITE
        val muted = if (lightTheme) Color.rgb(104, 112, 125) else Color.LTGRAY
        val purple = Color.rgb(155, 134, 200)
        window.statusBarColor = pageBackground
        window.navigationBarColor = pageBackground
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (lightTheme) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pageBackground)
        }
        addressBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(7), dp(8), dp(4))
            setBackgroundColor(pageBackground)
        }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(7), dp(7), dp(7), dp(7))
            setBackgroundColor(pageBackground)
        }
        fun action(parent: LinearLayout, label: String, weight: Float = 1f, accent: Boolean = false, click: () -> Unit): Button = Button(this).apply {
            text = label
            contentDescription = when (label) { "‹" -> "Back"; "›" -> "Forward"; "⌂" -> "Home"; "⋮" -> "More options"; "Go" -> "Search or open address"; else -> if (label.length <= 3) "Choose search engine" else "Open tabs" }
            isAllCaps = false
            textSize = 14f
            setTextColor(if (accent) Color.rgb(32, 16, 48) else foreground)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(if (accent) purple else surface)
            }
            minHeight = 0
            minimumHeight = 0
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(5), 0, dp(5), 0)
            setOnClickListener { click() }
            parent.addView(this, LinearLayout.LayoutParams(0, dp(46), weight).apply {
                setMargins(dp(3), 0, dp(3), 0)
            })
        }

        address = AutoCompleteTextView(this).apply {
            hint = "Search or enter address"
            isSingleLine = true
            threshold = 2
            suggestionsAdapter = object : ArrayAdapter<String>(this@MainActivity, android.R.layout.simple_dropdown_item_1line, mutableListOf()) {
                private val localFilter = object : android.widget.Filter() {
                    override fun performFiltering(constraint: CharSequence?) = FilterResults().apply { values = emptyList<String>(); count = 0 }
                    override fun publishResults(constraint: CharSequence?, results: FilterResults?) {
                        clear(); addAll(currentAddressSuggestions); notifyDataSetChanged()
                    }
                }
                override fun getFilter(): android.widget.Filter = localFilter
            }
            setAdapter(suggestionsAdapter)
            setOnItemClickListener { parent, _, position, _ -> navigateInput(parent.getItemAtPosition(position).toString()) }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) { updateAddressSuggestions(s?.toString().orEmpty()) }
            })
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setTextColor(foreground)
            setHintTextColor(muted)
            setPadding(dp(13), 0, dp(9), 0)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(15).toFloat()
                setColor(surface)
            }
            setOnEditorActionListener { _, actionId, event ->
                val hardwareEnter = actionId == EditorInfo.IME_NULL && event?.let { it.keyCode == android.view.KeyEvent.KEYCODE_ENTER && !it.isShiftPressed } == true
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_GO || hardwareEnter) { navigateInput(text.toString()); true } else false
            }
        }
        addressBar.addView(address, LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(2), 0, dp(3), 0) })
        providerButton = action(addressBar, settings.read().searchProvider.label.take(3).uppercase(), 0.72f) { chooseSearchProvider() }
        // Enter/Search submits the address; no separate Go button is shown.

        action(toolbar, "‹", click = { if (::browser.isInitialized) browser.goBack() })
        action(toolbar, "›", click = { if (::browser.isInitialized) browser.goForward() })
        action(toolbar, "⌂", accent = true, click = { navigate(settings.read().homePage) })
        tabButton = action(toolbar, "0 tabs", 1.25f, click = { showTabs() })
        action(toolbar, "⋮", click = { showMenu(toolbar.getChildAt(toolbar.childCount - 1)) })

        status = TextView(this).apply {
            text = "Nova · Ready"
            setTextColor(muted)
            textSize = 11f
            setPadding(dp(15), dp(2), dp(12), dp(5))
        }
        browserContainer = FrameLayout(this).apply { setBackgroundColor(pageBackground) }
        compactTabStripContent = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        compactTabStrip = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(dp(8), dp(2), dp(8), dp(2))
            addView(compactTabStripContent, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
            visibility = View.GONE
        }
        browserChrome = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(compactTabStrip, LinearLayout.LayoutParams(-1, dp(38)))
            addView(addressBar)
            addView(status)
        }
        root.addView(browserChrome)
        root.addView(browserContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(toolbar)
        setContentView(root)
    }

    private fun contextIdFor(mode: TabMode): String? = EphemeralContextRegistry.contextId(mode)

    private val browserSyncReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            refreshTabsAfterBrowserSync()
        }
    }
    private var browserSyncReceiverRegistered = false

    private fun registerBrowserSyncReceiver() {
        val filter = android.content.IntentFilter(BrowserSyncSignals.ACTION_BROWSER_SYNC_APPLIED)
        ContextCompat.registerReceiver(this, browserSyncReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        browserSyncReceiverRegistered = true
    }

    private fun refreshTabsAfterBrowserSync() {
        pendingPageSummaryRequest = null
        if (!::tabManager.isInitialized || !::tabRepository.isInitialized || !::browserContainer.isInitialized) return
        val oldTabs = tabManager.all()
        val oldActive = tabManager.active()
        val ephemeralTabs = oldTabs.filter { it.mode != TabMode.NORMAL }
        val restored = tabRepository.restore()
        val nextTabs = (restored + ephemeralTabs).distinctBy { it.id }
        val normalEngineIds = oldTabs.filter { it.mode == TabMode.NORMAL }.map { it.id }
        var closeFailed = false
        normalEngineIds.forEach { id ->
            val engine = engines[id] ?: return@forEach
            runCatching { engine.setActive(false) }
            if (runCatching { engine.close() }.isSuccess) engines.remove(id, engine)
            else {
                closeFailed = true
                if (id == oldActive?.id) runCatching { engine.setActive(true) }
            }
        }
        if (closeFailed) {
            pendingBrowserSyncRefresh = true
            (oldActive?.id?.takeIf { engines.containsKey(it) } ?: engines.keys.firstOrNull())?.let { selectTab(it) }
            Toast.makeText(this, "Cloud data is ready. Nova will apply the updated tab list after the remaining engine closes.", Toast.LENGTH_LONG).show()
            return
        }
        pendingBrowserSyncRefresh = false
        val activeId = oldActive?.takeIf { it.mode != TabMode.NORMAL }?.id ?: tabRepository.restoreActiveId()
        tabManager = BrowserTabManager(nextTabs, activeId)
        if (nextTabs.isEmpty()) tabManager.create(TabMode.NORMAL, settings.read().homePage)
        val selected = tabManager.activeTabId ?: tabManager.all().first().id
        selectTab(selected)
        Toast.makeText(this, "Synced bookmarks, history and tabs updated", Toast.LENGTH_SHORT).show()
    }

    private fun restoreOrCreateTabs() {
        val restored = tabRepository.restore()
        tabManager = BrowserTabManager(restored, tabRepository.restoreActiveId())
        if (tabManager.count() == 0) tabManager.create(TabMode.NORMAL, settings.read().homePage)
        val active = tabManager.activeTabId ?: tabManager.all().first().id
        selectTab(active)
    }

    private fun createEngine(tab: BrowserTab, load: Boolean): BrowserEngine {
        val browserSettings = settings.read()
        // Private and Guest Gecko sessions stay in the isolated process. Normal Gecko
        // is direct-only; 1VPN is routed through Cefrium with its authenticated HTTPS proxy.
        require(tab.mode == TabMode.NORMAL) {
            "Private and Guest Gecko sessions must run in the isolated Gecko process."
        }
        val networkPlan = BrowserNetworkRoutingPolicy.select(
            tab.mode, browserSettings.oneVpnEnabled, if (tab.engineOverride) tab.engine else null
        )
        val route = networkPlan.route
        val engine: BrowserEngine = when (networkPlan.engine) {
            EngineType.CEFRIUM -> CefriumBrowserEngine(this, route)
            EngineType.GECKO -> GeckoBrowserEngine(this)
        }
        engine.onInternalNavigation = { requestedUrl ->
            if (requestedUrl == NOVA_QUICK_SETTINGS_URL && tabManager.activeTabId == tab.id && currentUrl == NOVA_HOME_URL) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && tabManager.activeTabId == tab.id && currentUrl == NOVA_HOME_URL) {
                        showQuickSettings()
                    }
                }
                true
            } else false
        }
        if (engine is CefriumBrowserEngine) {
            engine.onProxyFailure = { error -> runOnUiThread {
                if (tab.id == tabManager.activeTabId && engines[tab.id] === engine) {
                    val routeName = if (route == BrowserNetworkRoute.TOR) "Tor" else "1VPN"
                    status.text = "Nova · $routeName connection unavailable"
                    Toast.makeText(this, "$routeName proxy failed (network error $error). Direct fallback is disabled.", Toast.LENGTH_LONG).show()
                }
            } }
            engine.onExternalDownloadCompleted = { url, title, path -> saveCefriumDownload(url, title, path) }
            engine.onPageDataUsageChanged = { bytes, blocked -> runOnUiThread {
                if (tab.id == tabManager.activeTabId && engines[tab.id] === engine) {
                    val mode = when {
                        engine.isOfflineMode() -> "Offline copy"
                        route == BrowserNetworkRoute.ONE_VPN -> "1VPN"
                        route == BrowserNetworkRoute.TOR -> "Tor"
                        else -> "Cefrium"
                    }
                    status.text = "Nova · $mode · ${formatBytes(bytes)} received · $blocked requests blocked"
                }
            } }
            engine.onOfflineCaptureFinished = { record, error -> runOnUiThread {
                val message = when {
                    record == null -> error ?: "Offline save failed"
                    record.hasNoKnownGaps -> "Saved offline · no failed/blocked requests detected · ${record.resourceCount} resources · ${formatBytes(record.byteCount)}"
                    else -> "Saved a partial offline copy · ${record.resourceCount} resources · ${formatBytes(record.byteCount)}"
                }
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            } }
            engine.onDownloadFailed = { url -> runOnUiThread {
                Toast.makeText(this, "Download failed: " + url, Toast.LENGTH_LONG).show()
            } }
        }
        if (engine is GeckoBrowserEngine) {
            engine.onMediaPlaybackChanged = { playing -> runOnUiThread {
                if (tab.id == tabManager.activeTabId) {
                    status.text = if (playing) "Nova · Video/audio playing · Gecko" else "Nova · Gecko engine"
                }
            } }
            engine.onFilePrompt = { prompt ->
                val result = GeckoResult<PromptResponse>()
                if (pendingFilePrompt != null) {
                    // One Android picker is allowed at a time. Never replace its owner:
                    // ActivityResult callbacks do not carry a Gecko tab/session identifier.
                    result.complete(prompt.dismiss())
                    runOnUiThread {
                        Toast.makeText(this, "Another tab already has a file picker open. Finish or cancel it first.", Toast.LENGTH_LONG).show()
                    }
                    result
                } else {
                    pendingFilePrompt = PendingGeckoFilePrompt(tab.id, engine, prompt, result)
                    runCatching {
                        if (prompt.type == FilePrompt.Type.FOLDER) folderPicker.launch(null)
                        else filePicker.launch(prompt.mimeTypes?.takeIf { it.isNotEmpty() } ?: arrayOf("*/*"))
                    }.onFailure {
                        pendingFilePrompt = null
                        result.complete(prompt.dismiss())
                        runOnUiThread {
                            Toast.makeText(this, "Nova could not open the file picker.", Toast.LENGTH_LONG).show()
                        }
                    }
                    result
                }
            }
            engine.onExternalResponse = { response ->
                if (tab.mode == TabMode.NORMAL) saveExternalResponse(response) else response.body?.close()
            }
            engine.onCrashRecovered = { runOnUiThread {
                if (tab.id == tabManager.activeTabId) status.text = "Nova · Page restored after engine recovery"
                Toast.makeText(this, "The page process restarted. Reload if needed.", Toast.LENGTH_SHORT).show()
            } }
        }
        engine.onTitleChanged = { title -> runOnUiThread {
            val titleTab = tabManager.find(tab.id)
            if (title.startsWith(NovaHomePage.BEST_SCORE_TITLE_PREFIX) &&
                titleTab?.mode == TabMode.NORMAL && titleTab.url == NOVA_HOME_URL) {
                title.removePrefix(NovaHomePage.BEST_SCORE_TITLE_PREFIX).toIntOrNull()
                    ?.takeIf { it in 0..1_000_000_000 }
                    ?.let { NovaHomePage.saveBestScore(this, it) }
                return@runOnUiThread
            }
            if (title.isNotBlank()) {
                val current = tabManager.find(tab.id)
                tabManager.update(tab.id) { it.copy(title = title.take(240)) }
                if (current?.mode == TabMode.NORMAL &&
                    (current.url.startsWith("http://") || current.url.startsWith("https://"))) {
                    runCatching { history.updateTitle(current.url, title, engine.type) }.onFailure {
                        Toast.makeText(this, "Browsing history couldn't be saved.", Toast.LENGTH_SHORT).show()
                    }
                }
                persistTabs(); updateTabCount()
            }
        } }
        engine.onPageStarted = { url -> runOnUiThread {
            pageGenerations[tab.id] = (pageGenerations[tab.id] ?: 0L) + 1L
            if (tabManager.activeTabId == tab.id) findDialogPageInvalidation?.invoke()
            if (pendingPageSummaryRequest?.tabId == tab.id) pendingPageSummaryRequest = null
            val tabState = tabManager.find(tab.id) ?: return@runOnUiThread
            val isNovaHome = url.startsWith("data:text/html;base64,")
            val storedUrl = if (isNovaHome) NOVA_HOME_URL else url
            val pageTitle = if (isNovaHome) "Nova" else url
            tabManager.update(tab.id) { it.copy(url = storedUrl, title = pageTitle, isLoading = false, progress = 100) }
            if (tab.id == tabManager.activeTabId) {
                currentUrl = storedUrl
                AutofillPageContext.update(this, storedUrl, tabState.mode,
                    allow = engine !is CefriumBrowserEngine || !engine.isOfflineMode())
                updateAddressBarVisibility(isNovaHome)
                address.setText(if (isNovaHome) "" else url)
                val engineName = if (engine is CefriumBrowserEngine && engine.isOfflineMode()) "Offline copy" else engineLabel(engine.type)
                status.text = "Nova · ${tab.mode.name.lowercase().replaceFirstChar { it.uppercase() }} · $engineName"
            }
            if (!isNovaHome && tabState.mode == TabMode.NORMAL &&
                (url.startsWith("http://") || url.startsWith("https://"))) {
                runCatching { history.record(url, pageTitle, engine.type) }.onFailure {
                    Toast.makeText(this, "Browsing history couldn't be saved.", Toast.LENGTH_SHORT).show()
                }
            }
            persistTabs(); updateTabCount()
        } }
        engine.onPageError = { failed -> runOnUiThread {
            val failedUrl = failed?.takeIf { it.isNotBlank() } ?: tabManager.find(tab.id)?.url ?: tab.url
            if (tab.id == tabManager.activeTabId) status.text = "Couldn't load $failedUrl"
            val canOfferFallback = tab.mode == TabMode.NORMAL && tab.id == tabManager.activeTabId && ::browser.isInitialized && browser === engine &&
                engine is CefriumBrowserEngine && !settings.read().oneVpnEnabled && !engine.isOfflineMode() &&
                engine.canSafelyHandoffCurrentPage() && NavigationHistoryPolicy.normalizeUrl(failedUrl) != null &&
                isSameActiveNavigation(tab.id, engine, failedUrl)
            if (canOfferFallback) {
                AlertDialog.Builder(this)
                    .setTitle("Page could not be opened")
                    .setMessage("This page failed in Cefrium. You can retry it in Gecko using its GET address only. Form data and page state will not be transferred.")
                    .setPositiveButton("Try Gecko") { _, _ -> handoffCurrentPageToGecko(tab.id, engine, failedUrl) }
                    .setNegativeButton("Retry") { _, _ ->
                        if (isSameActiveNavigation(tab.id, engine, failedUrl)) engine.loadUrl(failedUrl)
                        else Toast.makeText(this, "The page changed; no retry was started.", Toast.LENGTH_SHORT).show()
                    }
                    .setNeutralButton("Dismiss", null)
                    .show()
            } else {
                Toast.makeText(this, "Page failed to load. Check your connection or retry.", Toast.LENGTH_LONG).show()
            }
        } }
        if (load && tab.url.isNotBlank() && tab.url != "about:home" && tab.url != NOVA_HOME_URL) engine.loadUrl(tab.url)
        return engine
    }

    private fun engineLabel(type: EngineType): String = if (type == EngineType.CEFRIUM) "Cefrium" else "Gecko"

    private fun discardEngineAfterFailedActivation(id: String, engine: BrowserEngine) {
        runCatching { engine.setActive(false) }
        if (runCatching { engine.close() }.isSuccess) {
            engines.remove(id, engine)
            invalidatedEngineIds.remove(id)
        } else {
            // Never reuse an engine whose routing/configuration may be stale.
            invalidatedEngineIds += id
        }
    }

    private fun selectTab(id: String): Boolean {
        val previousId = tabManager.activeTabId
        if (splitSecondaryTabId != null && id != previousId && id != splitSecondaryTabId) {
            // Selecting a third tab exits split mode and closes the old secondary engine
            // before the new engine is created, so the live-engine budget is never exceeded.
            if (!exitSplitView(releaseSecondaryEngine = true)) return false
        }
        if (!tabManager.select(id)) return false
        val selected = tabManager.find(id) ?: return false
        if (id in invalidatedEngineIds) {
            val stale = engines[id]
            if (stale != null) {
                runCatching { stale.setActive(false) }
                if (runCatching { stale.close() }.isFailure) {
                    previousId?.let { tabManager.select(it) }
                    Toast.makeText(this, "Nova is still releasing this tab's previous engine. Try again shortly.", Toast.LENGTH_LONG).show()
                    return false
                }
                engines.remove(id, stale)
            }
            invalidatedEngineIds.remove(id)
        }
        if (splitSecondaryTabId == id) {
            splitSecondaryTabId = previousId?.takeIf { it != id && tabManager.find(it)?.mode == TabMode.NORMAL }
        }
        if (selected.mode != TabMode.NORMAL && splitSecondaryTabId != null) {
            splitSecondaryTabId = null
        }
        if (pendingPageSummaryRequest?.tabId != id) pendingPageSummaryRequest = null

        // On devices with <=5 GB RAM, close every other native engine before creating
        // or activating the target. This prevents a temporary two-engine peak during
        // Cefrium <-> GeckoView switching, not merely an eventual background eviction.
        val mustSerializeEngines = liveEngineLimit() <= 1
        if (mustSerializeEngines) {
            engines.entries.toList().filter { it.key != id }.forEach { (oldId, oldEngine) ->
                if (oldId == previousId) {
                    tabManager.update(oldId) { tab ->
                        if (currentUrl.isNotBlank()) tab.copy(url = currentUrl) else tab
                    }
                }
                val wasActive = oldId == previousId
                val closed = runCatching {
                    oldEngine.setActive(false)
                    if (wasActive) browserContainer.removeView(oldEngine.view)
                    oldEngine.close()
                }
                if (closed.isFailure) {
                    // Do not start another engine when native teardown is uncertain.
                    // Only reattach the engine that was actually hosting the active tab.
                    if (wasActive) runCatching {
                        oldEngine.setActive(true)
                        if (oldEngine.view.parent is ViewGroup) (oldEngine.view.parent as ViewGroup).removeView(oldEngine.view)
                        browserContainer.removeAllViews()
                        browserContainer.addView(oldEngine.view, FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                        ))
                        browser = oldEngine
                    }
                    previousId?.let { tabManager.select(it) }
                    Toast.makeText(this, "Nova kept the current engine because it did not close cleanly. No second engine was started.", Toast.LENGTH_LONG).show()
                    return false
                }
                engines.remove(oldId, oldEngine)
            }
        }

        val existing = engines[id]
        val engine = existing ?: try {
            createEngine(selected, load = true)
        } catch (error: Throwable) {
            val failedSecondaryId = splitSecondaryTabId
            splitSecondaryTabId = null
            failedSecondaryId?.takeIf { it != id && it != previousId }?.let { secondaryId ->
                engines[secondaryId]?.let { secondary -> discardEngineAfterFailedActivation(secondaryId, secondary) }
            }
            previousId?.let { previous ->
                tabManager.select(previous)
                restoreTabEngine(previous)
            }
            renderBrowserPanes()
            status.text = "Nova · ${if (selected.mode == TabMode.GUEST) "Tor" else if (selected.mode == TabMode.NORMAL && settings.read().oneVpnEnabled) "1VPN" else "Browser"} route unavailable"
            Toast.makeText(this, error.message ?: "Nova could not start this browser route. The protected connection was not bypassed.", Toast.LENGTH_LONG).show()
            return false
        }
        try {
            engines.values.forEach { if (it !== engine && it.view !== engines[splitSecondaryTabId]?.view) it.setActive(false) }
            engine.setActive(true)
            browser = engine
            if (existing == null) engines[id] = engine
            renderBrowserPanes()
        } catch (error: Throwable) {
            val failedSecondaryId = splitSecondaryTabId
            splitSecondaryTabId = null
            failedSecondaryId?.takeIf { it != id && it != previousId }?.let { secondaryId ->
                engines[secondaryId]?.let { secondary -> discardEngineAfterFailedActivation(secondaryId, secondary) }
            }
            discardEngineAfterFailedActivation(id, engine)
            previousId?.let { previous ->
                tabManager.select(previous)
                restoreTabEngine(previous)
            }
            renderBrowserPanes()
            status.text = "Nova · Browser could not be displayed"
            Toast.makeText(this, error.message ?: "Nova could not display this tab. Its previous route was restored when possible.", Toast.LENGTH_LONG).show()
            return false
        }
        val isHomeTab = selected.url == "about:home" || selected.url == NOVA_HOME_URL
        currentUrl = if (isHomeTab) NOVA_HOME_URL else selected.url
        AutofillPageContext.update(this, currentUrl, selected.mode,
            allow = engine !is CefriumBrowserEngine || !engine.isOfflineMode())
        updateAddressBarVisibility(isHomeTab)
        activeWorkspace = selected.workspace
        address.setText(if (isHomeTab) "" else selected.url)
        val routeLabel = when {
            selected.mode == TabMode.GUEST -> "Tor"
            selected.mode == TabMode.NORMAL && settings.read().oneVpnEnabled -> "1VPN"
            else -> engineLabel(engine.type)
        }
        status.text = "Nova · ${selected.mode.name.lowercase().replaceFirstChar { it.uppercase() }} · $routeLabel"
        updateTabCount(); persistTabs(); enforceLiveEngineBudget(id)
        if (isHomeTab) navigate(settings.read().homePage)
        return true
    }

    /** Recreate a closed tab from its last persisted URL if a low-memory engine switch fails. */
    private fun restoreTabEngine(id: String): Boolean {
        val tab = tabManager.find(id) ?: return false
        val restored = engines[id] ?: runCatching { createEngine(tab, load = true) }.getOrNull() ?: return false
        return runCatching {
            restored.setActive(true)
            browserContainer.removeAllViews()
            if (restored.view.parent is ViewGroup) (restored.view.parent as ViewGroup).removeView(restored.view)
            browserContainer.addView(restored.view, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
            browser = restored
            engines[id] = restored
        }.isSuccess
    }

    private fun renderBrowserPanes() {
        val primaryId = tabManager.activeTabId
        val secondaryId = splitSecondaryTabId
        val primaryEngine = primaryId?.let { engines[it] } ?: if (::browser.isInitialized) browser else null
        if (primaryEngine == null) {
            splitSecondaryTabId = null
            browserContainer.removeAllViews()
            return
        }
        if (secondaryId == null) {
            browserContainer.removeAllViews()
            if (primaryEngine.view.parent is ViewGroup) (primaryEngine.view.parent as ViewGroup).removeView(primaryEngine.view)
            browserContainer.addView(primaryEngine.view, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
            return
        }
        val primaryTab = primaryId?.let { tabManager.find(it) }
        val secondaryTab = tabManager.find(secondaryId)
        if (primaryTab == null || secondaryTab == null) {
            splitSecondaryTabId = null
            renderBrowserPanes()
            return
        }
        val decision = SplitViewPolicy.canEnter(liveEngineLimit(), primaryTab, secondaryTab)
        if (!decision.allowed) {
            splitSecondaryTabId = null
            renderBrowserPanes()
            return
        }
        if (secondaryId in invalidatedEngineIds) {
            val staleSecondary = engines[secondaryId]
            if (staleSecondary != null) {
                runCatching { staleSecondary.setActive(false) }
                if (runCatching { staleSecondary.close() }.isFailure) {
                    splitSecondaryTabId = null
                    renderBrowserPanes()
                    Toast.makeText(this, "Nova is still releasing the previous secondary engine. Split View was closed safely.", Toast.LENGTH_LONG).show()
                    return
                }
                engines.remove(secondaryId, staleSecondary)
            }
            invalidatedEngineIds.remove(secondaryId)
        }
        val existingSecondaryEngine = engines[secondaryId]
        val secondaryEngine = existingSecondaryEngine ?: runCatching { createEngine(secondaryTab, load = true) }.getOrNull()?.also {
            engines[secondaryId] = it
        }
        if (secondaryEngine == null) {
            splitSecondaryTabId = null
            renderBrowserPanes()
            Toast.makeText(this, "Could not open the second split-view pane.", Toast.LENGTH_SHORT).show()
            return
        }
        if (existingSecondaryEngine == null &&
            (secondaryTab.url == "about:home" || secondaryTab.url == NOVA_HOME_URL)
        ) {
            val homeSettings = settings.read()
            secondaryEngine.loadUrl(NovaHomePage.dataUri(homeSettings.searchProvider, homeSettings.homePageTheme, NovaHomePage.bestScore(this), NovaHomePage.isOffline(this)))
        }
        if (runCatching { secondaryEngine.setActive(true) }.isFailure) {
            splitSecondaryTabId = null
            discardEngineAfterFailedActivation(secondaryId, secondaryEngine)
            renderBrowserPanes()
            Toast.makeText(this, "The second split-view pane could not be activated. Split view was closed safely.", Toast.LENGTH_LONG).show()
            return
        }
        browserContainer.removeAllViews()
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val splitLayout = LinearLayout(this).apply {
            orientation = if (isLandscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }
        fun wrapPane(paneTabId: String, paneEngine: BrowserEngine, focused: Boolean): FrameLayout {
            val frame = FrameLayout(this).apply {
                setPadding(dp(2), dp(2), dp(2), dp(2))
                setBackgroundColor(if (focused) Color.rgb(155, 134, 200) else Color.rgb(42, 45, 62))
            }
            if (paneEngine.view.parent is ViewGroup) (paneEngine.view.parent as ViewGroup).removeView(paneEngine.view)
            frame.addView(paneEngine.view, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
            if (!focused) {
                val focusPill = Button(this).apply {
                    text = "Focus"
                    textSize = 11f
                    isAllCaps = false
                    alpha = 0.88f
                    setOnClickListener { selectTab(paneTabId) }
                }
                frame.addView(focusPill, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END
                ).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })
            }
            return frame
        }
        val paneParams = if (isLandscape) {
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        } else {
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val dividerParams = if (isLandscape) {
            LinearLayout.LayoutParams(dp(2), ViewGroup.LayoutParams.MATCH_PARENT)
        } else {
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2))
        }
        splitLayout.addView(wrapPane(primaryTab!!.id, primaryEngine, focused = true), paneParams)
        splitLayout.addView(View(this).apply { setBackgroundColor(Color.rgb(68, 72, 94)) }, dividerParams)
        splitLayout.addView(wrapPane(secondaryTab.id, secondaryEngine, focused = false), paneParams)
        browserContainer.addView(splitLayout, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
    }

    private fun promptSplitView() {
        val primary = tabManager.active()
        val limit = liveEngineLimit()
        if (limit < 2) {
            val reason = SplitViewPolicy.canEnter(limit, primary, primary).reason
                ?: "Split view is unavailable on this device."
            Toast.makeText(this, reason, Toast.LENGTH_LONG).show()
            return
        }
        if (primary == null || primary.mode != TabMode.NORMAL) {
            Toast.makeText(this, "Split view is available only for Normal browsing tabs.", Toast.LENGTH_SHORT).show()
            return
        }
        val candidates = tabManager.normalTabs().filter { it.id != primary.id }
        val labels = candidates.map { it.title.ifBlank { it.url } } + "+ Open new Normal tab in split view"
        AlertDialog.Builder(this)
            .setTitle("Split view · choose second tab")
            .setItems(labels.toTypedArray()) { _, index ->
                if (tabManager.activeTabId != primary.id || tabManager.find(primary.id)?.mode != TabMode.NORMAL) {
                    Toast.makeText(this, "The active tab changed. Reopen Split view from the tab you want to keep.", Toast.LENGTH_SHORT).show()
                    return@setItems
                }
                if (index < candidates.size) {
                    enterSplitView(candidates[index].id)
                } else {
                    if (!tabManager.canCreate(TabMode.NORMAL)) {
                        Toast.makeText(this, "Maximum number of normal tabs reached.", Toast.LENGTH_SHORT).show()
                        return@setItems
                    }
                    val created = tabManager.create(TabMode.NORMAL, settings.read().homePage)
                    tabManager.setWorkspace(created.id, activeWorkspace)
                    tabManager.select(primary.id)
                    persistTabs(); updateTabCount()
                    enterSplitView(created.id)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun enterSplitView(secondaryId: String) {
        val activeId = tabManager.activeTabId
        val decision = SplitViewPolicy.canEnter(liveEngineLimit(), tabManager.active(), tabManager.find(secondaryId))
        if (!decision.allowed || activeId == null) {
            Toast.makeText(this, decision.reason ?: "Split view unavailable.", Toast.LENGTH_LONG).show()
            return
        }
        if (engines[secondaryId] == null) {
            while (engines.size >= liveEngineLimit()) {
                val candidate = engines.entries.firstOrNull { (candidateId, _) ->
                    candidateId != activeId && candidateId != secondaryId &&
                        BrowserEngineEvictionPolicy.canEvict(tabManager.find(candidateId)?.mode, isActive = false)
                }
                if (candidate == null) {
                    Toast.makeText(this, "Close another Normal tab before opening Split view; Nova could not safely free a second engine slot.", Toast.LENGTH_LONG).show()
                    return
                }
                val closed = runCatching {
                    candidate.value.setActive(false)
                    candidate.value.close()
                }.isSuccess
                if (!closed) {
                    Toast.makeText(this, "Nova could not safely close a background engine. Split view was not started.", Toast.LENGTH_LONG).show()
                    return
                }
                engines.remove(candidate.key, candidate.value)
            }
        }
        splitSecondaryTabId = secondaryId
        renderBrowserPanes()
        tabManager.activeTabId?.let { enforceLiveEngineBudget(it) }
    }

    private fun swapSplitViewPanes() {
        val secondaryId = splitSecondaryTabId ?: return
        selectTab(secondaryId)
    }

    private fun exitSplitView(releaseSecondaryEngine: Boolean = true): Boolean {
        val secondaryId = splitSecondaryTabId ?: return true
        val secondaryEngine = engines[secondaryId]
        if (secondaryEngine != null) {
            runCatching { secondaryEngine.setActive(false) }
            if (releaseSecondaryEngine) {
                if (runCatching { secondaryEngine.close() }.isFailure) {
                    // A failed native close may have already released the Gecko session.
                    // Quarantine it instead of reactivating a potentially unusable pane.
                    invalidatedEngineIds += secondaryId
                    splitSecondaryTabId = null
                    renderBrowserPanes()
                    Toast.makeText(this, "Nova could not fully release the secondary engine. Split View was closed safely; the tab will be reloaded before reuse.", Toast.LENGTH_LONG).show()
                    return false
                }
                engines.remove(secondaryId, secondaryEngine)
            }
        }
        splitSecondaryTabId = null
        renderBrowserPanes()
        tabManager.activeTabId?.let { enforceLiveEngineBudget(it) }
        return true
    }

    /**
     * Private and Guest run in a dedicated Gecko process. Close main-process
     * native engines first so low-RAM phones never keep both engines live.
     */
    private fun launchIsolatedMode(mode: TabMode, url: String) {
        require(mode == TabMode.PRIVATE || mode == TabMode.GUEST)
        splitSecondaryTabId = null
        val activeId = tabManager.activeTabId
        if (activeId != null && currentUrl.isNotBlank()) {
            tabManager.update(activeId) { it.copy(url = currentUrl) }
        }
        // Close background engines first and the active Cefrium engine last.
        // If any background engine refuses teardown, the current tab is still usable.
        val teardownOrder = engines.entries.toList().sortedBy { if (it.key == activeId) 1 else 0 }
        for ((id, engine) in teardownOrder) {
            runCatching { engine.setActive(false) }
            val closed = runCatching {
                if (engine.view.parent is ViewGroup) (engine.view.parent as ViewGroup).removeView(engine.view)
                engine.close()
            }
            if (closed.isFailure) {
                if (id == activeId) runCatching {
                    engine.setActive(true)
                    browserContainer.removeAllViews()
                    browserContainer.addView(engine.view, FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                    ))
                    browser = engine
                }
                Toast.makeText(this, "Nova could not close the current engine safely. Private/Guest mode was not started.", Toast.LENGTH_LONG).show()
                return
            }
            engines.remove(id, engine)
        }
        browserContainer.removeAllViews()
        isolatedModeLaunched = true
        val launch = Intent(this, IsolatedGeckoActivity::class.java)
            .putExtra(IsolatedGeckoActivity.EXTRA_MODE, mode.name)
            .putExtra(IsolatedGeckoActivity.EXTRA_INITIAL_URL, url)
        runCatching { startActivity(launch) }.onFailure { error ->
            isolatedModeLaunched = false
            activeId?.let { selectTab(it) }
            Toast.makeText(this, error.message ?: "Nova could not open the isolated browser mode.", Toast.LENGTH_LONG).show()
        }
    }

    private fun createTab(mode: TabMode = TabMode.NORMAL, url: String = settings.read().homePage) {
        if (mode == TabMode.PRIVATE || mode == TabMode.GUEST) {
            launchIsolatedMode(mode, url)
            return
        }
        createTabInternal(mode, url)
    }

    private fun createTabInternal(mode: TabMode, url: String) {
        if (splitSecondaryTabId != null && !exitSplitView(releaseSecondaryEngine = true)) {
            Toast.makeText(this, "Nova could not safely close Split View, so no new tab was created.", Toast.LENGTH_LONG).show()
            return
        }
        if (!tabManager.canCreate(mode)) {
            val message = if (mode == TabMode.NORMAL) {
                "You can keep up to ${BrowserTabManager.MAX_NORMAL_TABS} normal tabs. Close one before creating another."
            } else {
                "Private and Guest modes share a limit of ${BrowserTabManager.MAX_EPHEMERAL_TABS} tabs to protect memory and session data."
            }
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            return
        }
        val previousActiveId = tabManager.activeTabId
        if (!EphemeralContextRegistry.registerTab(mode)) {
            Toast.makeText(this, "The previous ${mode.name.lowercase()} session is still closing. Try again after Nova retries cleanup.", Toast.LENGTH_LONG).show()
            return
        }
        val tab = tabManager.create(mode, url)
        tabManager.setWorkspace(tab.id, activeWorkspace)
        if (mode != TabMode.NORMAL && tabManager.all().count { it.mode != TabMode.NORMAL } == BrowserTabManager.MAX_EPHEMERAL_TABS && !ephemeralMemoryWarningShown) {
            ephemeralMemoryWarningShown = true
            Toast.makeText(this, "Private and Guest sessions stay isolated and use extra memory. Close them when finished.", Toast.LENGTH_LONG).show()
        }
        if (!selectTab(tab.id)) {
            tabManager.close(tab.id)
            EphemeralContextRegistry.unregisterTab(this, mode)
            previousActiveId?.let { selectTab(it) }
            Toast.makeText(this, "The new tab was not opened because its required network route could not be established.", Toast.LENGTH_LONG).show()
        }
    }

    /** Use one live native engine on low-memory phones; allow two only with a larger memory class. */
    private fun liveEngineLimit(): Int {
        val manager = getSystemService(ActivityManager::class.java) ?: return 1
        val memoryInfo = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        val totalRamMb = memoryInfo.totalMem / (1024L * 1024L)
        return MemoryBudgetPolicy.maxLiveEngines(totalRamMb, manager.memoryClass, manager.isLowRamDevice, memoryPressure)
    }

    private fun enforceLiveEngineBudget(activeId: String) {
        val secondaryId = splitSecondaryTabId
        if (secondaryId != null && SplitViewPolicy.shouldExitOnBudgetChange(liveEngineLimit(), tabManager.find(activeId), tabManager.find(secondaryId))) {
            engines[secondaryId]?.let { runCatching { it.setActive(false) } }
            splitSecondaryTabId = null
            renderBrowserPanes()
            Toast.makeText(this, "Split view closed to stay within the device memory budget.", Toast.LENGTH_SHORT).show()
        }
        val pinnedIds = setOfNotNull(activeId, splitSecondaryTabId)
        while (engines.size > liveEngineLimit()) {
            val candidate = engines.keys.filter { id ->
                id !in pinnedIds && BrowserEngineEvictionPolicy.canEvict(tabManager.find(id)?.mode, isActive = false)
            }.minByOrNull { id -> tabManager.find(id)?.lastAccessedAt ?: Long.MIN_VALUE } ?: break
            val old = engines[candidate] ?: continue
            runCatching { old.setActive(false) }
            if (runCatching { old.close() }.isSuccess) {
                engines.remove(candidate, old)
            } else {
                // Keep an evicted background engine inactive if native close failed.
                Toast.makeText(this, "Nova kept this tab's engine alive because it did not close cleanly", Toast.LENGTH_LONG).show()
                break
            }
        }
    }

    private fun closeTab(id: String): Boolean {
        if (tabManager.find(id) == null) return false
        if (splitSecondaryTabId != null && id == tabManager.activeTabId) {
            if (!exitSplitView(releaseSecondaryEngine = true)) return false
        } else if (splitSecondaryTabId == id) {
            val secondaryEngine = engines[id]
            if (secondaryEngine != null) {
                runCatching { secondaryEngine.setActive(false) }
                if (runCatching { secondaryEngine.close() }.isFailure) {
                    // Do not reactivate a possibly half-destroyed Gecko session.
                    // Keep it quarantined until a later selection can close/recreate it.
                    invalidatedEngineIds += id
                    splitSecondaryTabId = null
                    renderBrowserPanes()
                    Toast.makeText(this, "Nova could not fully release the secondary engine. Split View was closed safely; the tab will be reloaded before reuse.", Toast.LENGTH_LONG).show()
                    return false
                }
                engines.remove(id, secondaryEngine)
            }
            splitSecondaryTabId = null
            renderBrowserPanes()
        }
        val closedActive = tabManager.activeTabId == id
        val closingMode = tabManager.find(id)?.mode ?: TabMode.NORMAL
        val engine = engines[id]
        if (engine != null) {
            val wasActive = tabManager.activeTabId == id
            runCatching { engine.setActive(false) }
            if (runCatching { engine.close() }.isFailure) {
                runCatching { engine.setActive(wasActive) }
                Toast.makeText(this, "The browser engine could not close safely. The tab was kept; try closing it again.", Toast.LENGTH_LONG).show()
                return false
            }
            engines.remove(id, engine)
        }
        AiConversationGenerationRegistry.invalidate(id)
        activeAiRequests[id]?.cancel()
        AiConversationGenerationRegistry.inFlightTabs.remove(id)
        if (pendingPageSummaryRequest?.tabId == id) pendingPageSummaryRequest = null
        activeBrowserAgentCancellations.remove(id)?.invoke()
        if (closingMode != TabMode.NORMAL) aiConversations.clear(id, false)
        else {
            aiConversations.clearLiveAttachments(id)
            runCatching { com.nova.browser.ai.BrowserAgentCheckpointStore(this).clear(id) }
        }
        val next = tabManager.close(id)
        EphemeralContextRegistry.unregisterTab(this, closingMode)
        if (pendingBrowserSyncRefresh) {
            refreshTabsAfterBrowserSync()
            return true
        }
        if (closedActive) {
            if (next == null) {
                val fresh = tabManager.create(TabMode.NORMAL, settings.read().homePage)
                selectTab(fresh.id)
            } else selectTab(next.id)
        }
        persistTabs(if (closingMode == TabMode.NORMAL) setOf(id) else emptySet()); updateTabCount()
        return tabManager.find(id) == null
    }

    private fun updateTabCount() {
        if (::tabButton.isInitialized && ::tabManager.isInitialized) tabButton.text = "${tabManager.count()} tabs"
        updateCompactTabStrip()
    }

    private fun updateCompactTabStrip() {
        if (!::compactTabStrip.isInitialized || !::compactTabStripContent.isInitialized || !::tabManager.isInitialized || !::settings.isInitialized) return
        val enabled = settings.read().compactTabSelectorEnabled
        compactTabStrip.visibility = if (enabled) View.VISIBLE else View.GONE
        if (!enabled) return
        compactTabStripContent.removeAllViews()
        val light = settings.read().homePageTheme.name == "LIGHT"
        val foreground = if (light) Color.rgb(64, 56, 74) else Color.rgb(231, 225, 239)
        val muted = if (light) Color.rgb(130, 123, 137) else Color.rgb(184, 177, 194)
        val surface = if (light) Color.WHITE else Color.rgb(36, 33, 44)
        val accent = Color.rgb(155, 134, 200)
        var activeChip: View? = null
        tabManager.all().filter { it.mode == TabMode.NORMAL }.forEach { tab ->
            val selected = tab.id == tabManager.activeTabId
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(9), 0, dp(5), 0)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(if (selected) if (light) Color.rgb(241, 235, 250) else Color.rgb(57, 48, 72) else surface)
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(if (selected) 1 else 0), if (selected) accent else surface)
                }
                contentDescription = "Switch to ${tab.title}"
                setOnClickListener { selectTab(tab.id) }
            }
            val name = TextView(this).apply {
                text = (tab.title.ifBlank { tab.url.ifBlank { "New tab" } }).take(22)
                textSize = 11f
                setTextColor(if (selected) foreground else muted)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            chip.addView(name, LinearLayout.LayoutParams(dp(92), -2))
            val close = TextView(this).apply {
                text = "×"; textSize = 16f; gravity = Gravity.CENTER
                setTextColor(if (selected) foreground else muted)
                contentDescription = "Close ${tab.title}"
                setPadding(dp(5), 0, dp(2), 0)
                setOnClickListener { closeTab(tab.id) }
            }
            chip.addView(close, LinearLayout.LayoutParams(dp(24), dp(30)))
            compactTabStripContent.addView(chip, LinearLayout.LayoutParams(-2, dp(30)).apply { marginEnd = dp(5) })
            if (selected) activeChip = chip
        }
        val add = TextView(this).apply {
            text = "+"; textSize = 19f; gravity = Gravity.CENTER; setTextColor(accent)
            contentDescription = "Open new tab"
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(surface); cornerRadius = dp(10).toFloat(); setStroke(dp(1), accent)
            }
            setOnClickListener { createTab() }
        }
        compactTabStripContent.addView(add, LinearLayout.LayoutParams(dp(34), dp(30)))
        activeChip?.let { chip -> chip.post {
            val left = chip.left
            val right = chip.right
            val viewportLeft = compactTabStrip.scrollX
            val viewportRight = viewportLeft + compactTabStrip.width
            when {
                left < viewportLeft -> compactTabStrip.smoothScrollTo(left, 0)
                right > viewportRight -> compactTabStrip.smoothScrollTo(right - compactTabStrip.width, 0)
            }
        } }
    }
    private fun persistTabs(removedIds: Set<String> = emptySet()) {
        // The cloud snapshot is already authoritative; never merge-save stale in-memory
        // tabs while a native engine is preventing the UI from applying that snapshot.
        if (pendingBrowserSyncRefresh || !::tabRepository.isInitialized || !::tabManager.isInitialized) return
        runCatching { tabRepository.save(tabManager.all(), tabManager.activeTabId, removedIds) }
            .onFailure { error ->
                android.util.Log.e("NovaBrowser", "Could not persist the current tab snapshot", error)
                if (!isFinishing && !isDestroyed) Toast.makeText(this, "Tabs remain open, but their latest state could not be saved.", Toast.LENGTH_LONG).show()
            }
    }

    private fun showQuickSettings() {
        if (!::browser.isInitialized || !::settings.isInitialized || !::browserContainer.isInitialized) return
        val initial = settings.read()
        val light = initial.homePageTheme.name == "LIGHT"
        val surface = if (light) Color.WHITE else Color.rgb(36, 33, 44)
        val foreground = if (light) Color.rgb(64, 56, 74) else Color.rgb(231, 225, 239)
        val muted = if (light) Color.rgb(130, 123, 137) else Color.rgb(184, 177, 194)
        val outline = if (light) Color.rgb(234, 230, 239) else Color.rgb(56, 51, 66)
        val purple = Color.rgb(155, 134, 200)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(5), dp(8), dp(5))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(surface)
                cornerRadius = dp(15).toFloat()
                setStroke(dp(1), outline)
            }
        }
        val popup = PopupWindow(panel, dp(224), ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = dp(12).toFloat()
        }
        panel.addView(TextView(this).apply {
            text = "Quick Settings"
            textSize = 12f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(foreground)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(3), 0, 0, dp(4))
        }, LinearLayout.LayoutParams(-1, dp(26)))

        fun addSetting(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean, Switch) -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(3), 0, dp(1), 0)
                minimumHeight = dp(30)
            }
            val title = TextView(this).apply {
                text = label
                textSize = 11.5f
                includeFontPadding = false
                setTextColor(if (enabled) foreground else muted)
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(title, LinearLayout.LayoutParams(0, -1, 1f))
            val toggle = Switch(this).apply {
                isChecked = checked
                isEnabled = enabled
                showText = false
                minWidth = dp(40)
                minimumWidth = dp(40)
                minimumHeight = dp(25)
                scaleX = 0.82f
                scaleY = 0.82f
                thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                trackTintList = android.content.res.ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(purple, if (light) Color.rgb(205, 201, 211) else Color.rgb(91, 85, 101))
                )
            }
            row.addView(toggle, LinearLayout.LayoutParams(dp(44), dp(30)))
            toggle.contentDescription = label
            val changeListener = android.widget.CompoundButton.OnCheckedChangeListener { _, value -> onChange(value, toggle) }
            toggle.tag = changeListener
            toggle.setOnCheckedChangeListener(changeListener)
            row.alpha = if (enabled) 1f else 0.55f
            panel.addView(row, LinearLayout.LayoutParams(-1, dp(30)))
        }

        fun restoreToggle(toggle: Switch, checked: Boolean) {
            val listener = toggle.tag as? android.widget.CompoundButton.OnCheckedChangeListener
            toggle.setOnCheckedChangeListener(null)
            toggle.isChecked = checked
            toggle.setOnCheckedChangeListener(listener)
        }

        fun applyPrivacySetting(toggle: Switch, transform: (com.nova.browser.data.BrowserSettings) -> com.nova.browser.data.BrowserSettings) {
            val before = settings.read()
            val after = runCatching { settings.update(transform) }.getOrElse {
                restoreToggle(toggle, !toggle.isChecked)
                Toast.makeText(this, "Setting could not be saved. Try again.", Toast.LENGTH_LONG).show()
                return
            }
            if (after != before && !restartLiveSessionsForPrivacyChange { settings.update { before } }) {
                val previousValue = when {
                    after.trackingProtection != before.trackingProtection -> before.trackingProtection
                    after.dataSaver != before.dataSaver -> before.dataSaver
                    after.fingerprintingProtection != before.fingerprintingProtection -> before.fingerprintingProtection
                    after.secureDnsEnabled != before.secureDnsEnabled -> before.secureDnsEnabled
                    else -> before.oneVpnEnabled
                }
                restoreToggle(toggle, previousValue)
                Toast.makeText(this, "Privacy setting was rolled back. Please retry.", Toast.LENGTH_LONG).show()
            }
        }

        addSetting("Block ads and trackers", initial.trackingProtection) { value, toggle ->
            applyPrivacySetting(toggle) { it.copy(trackingProtection = value) }
        }
        addSetting("Data Saver", initial.dataSaver, enabled = browser.type == EngineType.CEFRIUM) { value, toggle ->
            applyPrivacySetting(toggle) { it.copy(dataSaver = value) }
        }
        addSetting("Reduce fingerprinting", initial.fingerprintingProtection) { value, toggle ->
            applyPrivacySetting(toggle) { it.copy(fingerprintingProtection = value) }
        }
        addSetting("Use Secure DNS", initial.secureDnsEnabled) { value, toggle ->
            applyPrivacySetting(toggle) { it.copy(secureDnsEnabled = value) }
        }
        addSetting("1VPN · Cefrium only", initial.oneVpnEnabled) { value, toggle ->
            applyPrivacySetting(toggle) { it.copy(oneVpnEnabled = value) }
        }
        addSetting("Desktop site", desktopMode) { value, _ ->
            desktopMode = value
            browser.setDesktopMode(value)
            Toast.makeText(this, if (value) "Desktop site enabled" else "Mobile site enabled", Toast.LENGTH_SHORT).show()
        }

        val divider = View(this).apply { setBackgroundColor(outline) }
        panel.addView(divider, LinearLayout.LayoutParams(-1, dp(1)).apply {
            topMargin = dp(4); bottomMargin = dp(3)
        })
        fun addLink(label: String, action: () -> Unit) {
            val link = TextView(this).apply {
                text = label
                textSize = 11.5f
                includeFontPadding = false
                setTextColor(foreground)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(3), 0, 0, 0)
                isClickable = true
                isFocusable = true
                setOnClickListener { popup.dismiss(); action() }
                val selectable = android.util.TypedValue()
                theme.resolveAttribute(android.R.attr.selectableItemBackground, selectable, true)
                background = if (selectable.resourceId != 0) {
                    androidx.core.content.ContextCompat.getDrawable(this@MainActivity, selectable.resourceId)
                } else null
            }
            panel.addView(link, LinearLayout.LayoutParams(-1, dp(27)))
        }
        addLink("Nova Firewall") { showFirewallSettings() }
        addLink("AI Assistant") { showAiAssistant() }
        if (browser is CefriumBrowserEngine && tabManager.active()?.mode == TabMode.NORMAL) {
            addLink("Site privacy settings") { showSitePrivacySettings() }
        }
        addLink("Downloads") { showDownloads() }
        addLink("Bookmarks") { showBookmarks() }
        if (tabManager.active()?.mode == TabMode.NORMAL) addLink("Reading list") { showReadingList() }
        addLink("History") { showHistory() }
        addLink("All settings") { showSettings() }
        popup.showAtLocation(window.decorView, Gravity.TOP or Gravity.END, dp(12), dp(66))
    }

    private fun showMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add("New tab").setOnMenuItemClickListener { createTab(); true }
            menu.add("New private tab").setOnMenuItemClickListener { createTab(TabMode.PRIVATE); true }
            menu.add("New guest tab").setOnMenuItemClickListener { createTab(TabMode.GUEST); true }
            menu.add("All tabs / groups").setOnMenuItemClickListener { showTabs(); true }
            menu.add("Bookmarks").setOnMenuItemClickListener { showBookmarks(); true }
            if (tabManager.active()?.mode == TabMode.NORMAL) {
                menu.add("Reading list").setOnMenuItemClickListener { showReadingList(); true }
                menu.add("Save to Reading List").setOnMenuItemClickListener { addCurrentToReadingList(); true }
            }
            menu.add("History").setOnMenuItemClickListener { showHistory(); true }
            menu.add("Downloads").setOnMenuItemClickListener { showDownloads(); true }
            menu.add("Nova Firewall").setOnMenuItemClickListener { showFirewallSettings(); true }
            menu.add("Password vault").setOnMenuItemClickListener { openPasswordVault(); true }
            menu.add("Nova account").setOnMenuItemClickListener { showNovaAccount(); true }
            menu.add("AI assistant").setOnMenuItemClickListener { showAiAssistant(); true }
            menu.add("AI provider API keys").setOnMenuItemClickListener { showAiKeyManager(); true }
            menu.add("Generate AI image").setOnMenuItemClickListener { showAiImageGenerator(); true }
            menu.add("News & sports").setOnMenuItemClickListener { showNewsFeed(); true }
            menu.add("Add bookmark").setOnMenuItemClickListener { addCurrentBookmark(); true }
            menu.add("Group current tab").setOnMenuItemClickListener { promptGroupCurrent(); true }
            menu.add("Move to workspace").setOnMenuItemClickListener { promptWorkspaceCurrent(); true }
            if (splitSecondaryTabId == null) {
                menu.add("Split view").apply {
                    isEnabled = tabManager.active()?.mode == TabMode.NORMAL
                    setOnMenuItemClickListener { promptSplitView(); true }
                }
            } else {
                menu.add("Swap split panes").setOnMenuItemClickListener { swapSplitViewPanes(); true }
                menu.add("Exit split view").setOnMenuItemClickListener { exitSplitView(); true }
            }
            menu.add("Search engine").setOnMenuItemClickListener { chooseSearchProvider(); true }
            menu.add("Homepage and settings").setOnMenuItemClickListener { showSettings(); true }
            menu.add("Reader view").apply {
                isEnabled = currentUrl.startsWith("https://") || currentUrl.startsWith("http://")
                setOnMenuItemClickListener { showReaderView(); true }
            }
            menu.add("Translate page to English").apply {
                isEnabled = currentUrl.startsWith("https://") || currentUrl.startsWith("http://")
                setOnMenuItemClickListener { confirmTranslateCurrentPage(); true }
            }
            menu.add("Site privacy settings").apply {
                isEnabled = browser is CefriumBrowserEngine && tabManager.active()?.mode == TabMode.NORMAL
                setOnMenuItemClickListener { showSitePrivacySettings(); true }
            }
            menu.add(if (desktopMode) "Mobile site" else "Desktop site").setOnMenuItemClickListener {
                desktopMode = !desktopMode; browser.setDesktopMode(desktopMode)
                Toast.makeText(this@MainActivity, if (desktopMode) "Desktop site enabled" else "Mobile site enabled", Toast.LENGTH_SHORT).show(); true
            }
            menu.add("Share page").setOnMenuItemClickListener { shareCurrentPage(); true }
            menu.add("Download current page").setOnMenuItemClickListener { downloadCurrentPage(); true }
            menu.add("Save page offline").apply {
                isEnabled = browser is CefriumBrowserEngine && tabManager.active()?.mode == TabMode.NORMAL &&
                    (currentUrl.startsWith("https://") || currentUrl.startsWith("http://"))
                setOnMenuItemClickListener { saveCurrentPageOffline(); true }
            }
            menu.add("Offline pages").apply {
                isEnabled = browser is CefriumBrowserEngine
                setOnMenuItemClickListener { showOfflinePages(); true }
            }
            menu.add("Page data usage").apply {
                isEnabled = browser is CefriumBrowserEngine
                setOnMenuItemClickListener { showPageDataUsage(); true }
            }
            menu.add("Find in page").apply {
                isEnabled = currentUrl.startsWith("https://") || currentUrl.startsWith("http://")
                setOnMenuItemClickListener { showFindInPage(); true }
            }
            menu.add("Exit offline copy").apply {
                isVisible = (browser as? CefriumBrowserEngine)?.isOfflineMode() == true
                setOnMenuItemClickListener {
                    val engine = browser as? CefriumBrowserEngine
                    if (engine?.exitOfflineMode() == true) status.text = "Nova · Normal · Cefrium · Online"
                    true
                }
            }
            menu.add("Open current page in Gecko (GET only)").apply {
                isEnabled = browser.canSafelyHandoffCurrentPage() && browser.type == EngineType.CEFRIUM &&
                    (browser as? CefriumBrowserEngine)?.isOfflineMode() != true && !settings.read().oneVpnEnabled
                setOnMenuItemClickListener { handoffCurrentPageToGecko(); true }
            }
            menu.add("Picture in picture").apply {
                isEnabled = ::browser.isInitialized && PictureInPicturePolicy.canEnter(
                    tabManager.active()?.mode, browser.isMediaPlaying()
                )
                setOnMenuItemClickListener { enterBrowserPictureInPicture(); true }
            }
            menu.add("Reload").setOnMenuItemClickListener { browser.reload(); true }
            show()
        }
    }

    private fun showFindInPage() {
        val engine = browser
        val tabId = tabManager.activeTabId
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(4))
        }
        val queryInput = EditText(this).apply {
            hint = "Find on this page"
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            setSelectAllOnFocus(false)
            minHeight = dp(48)
        }
        val matchCount = TextView(this).apply {
            text = "Enter text to find"
            textSize = 12f
            setPadding(dp(6), 0, dp(6), 0)
            contentDescription = text
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        fun findButton(label: String, description: String, click: () -> Unit) = Button(this).apply {
            text = label
            contentDescription = description
            isAllCaps = false
            minWidth = dp(48)
            minimumWidth = dp(48)
            minHeight = dp(48)
            minimumHeight = dp(48)
            setPadding(dp(4), 0, dp(4), 0)
            setOnClickListener { click() }
        }
        val previousButton = findButton("↑", "Previous match") {}
        val nextButton = findButton("↓", "Next match") {}
        row.addView(queryInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(matchCount)
        row.addView(previousButton)
        row.addView(nextButton)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Find in page")
            .setView(row)
            .setNegativeButton("Done", null)
            .create()
        var requestVersion = 0
        var pendingSearch: Runnable? = null
        var lastSubmittedQuery = ""
        fun updateMatchCount(value: String) {
            matchCount.text = value
            matchCount.contentDescription = value
        }
        fun issueFind(query: String, forward: Boolean, newSearch: Boolean) {
            val normalized = query.trim()
            if (normalized.isEmpty()) {
                requestVersion++
                lastSubmittedQuery = ""
                updateMatchCount("Enter text to find")
                engine.clearFindInPage()
                return
            }
            lastSubmittedQuery = normalized
            val thisRequest = ++requestVersion
            val thisPageGeneration = pageGenerations[tabId] ?: 0L
            updateMatchCount("Searching…")
            engine.findInPage(normalized, forward, newSearch) { result ->
                runOnUiThread {
                    if (thisRequest != requestVersion || thisPageGeneration != (pageGenerations[tabId] ?: 0L) ||
                        !dialog.isShowing || browser !== engine || tabManager.activeTabId != tabId) return@runOnUiThread
                    updateMatchCount(when {
                        result == null -> "Search unavailable"
                        result.totalMatches == 0 || result.activeMatch == 0 -> "No matches"
                        result.totalMatches < 0 -> "Match ${result.activeMatch} · total unavailable"
                        else -> "${result.activeMatch}/${result.totalMatches}"
                    })
                }
            }
        }
        val pageInvalidation: () -> Unit = {
            requestVersion++
            pendingSearch?.let(queryInput::removeCallbacks)
            lastSubmittedQuery = ""
            engine.clearFindInPage()
            updateMatchCount("Page changed · search again")
        }
        findDialogPageInvalidation = pageInvalidation
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                pendingSearch?.let(queryInput::removeCallbacks)
                val query = s?.toString().orEmpty()
                requestVersion++
                if (query.isBlank()) {
                    lastSubmittedQuery = ""
                    updateMatchCount("Enter text to find")
                    engine.clearFindInPage()
                    return
                }
                val search = Runnable { issueFind(query, true, true) }
                pendingSearch = search
                queryInput.postDelayed(search, 220)
            }
        }
        queryInput.addTextChangedListener(watcher)
        queryInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_GO) {
                pendingSearch?.let(queryInput::removeCallbacks)
                issueFind(queryInput.text.toString(), true, true)
                true
            } else false
        }
        previousButton.setOnClickListener {
            pendingSearch?.let(queryInput::removeCallbacks)
            val query = queryInput.text.toString()
            issueFind(query, false, query.trim() != lastSubmittedQuery)
        }
        nextButton.setOnClickListener {
            pendingSearch?.let(queryInput::removeCallbacks)
            val query = queryInput.text.toString()
            issueFind(query, true, query.trim() != lastSubmittedQuery)
        }
        dialog.setOnDismissListener {
            pendingSearch?.let(queryInput::removeCallbacks)
            queryInput.removeTextChangedListener(watcher)
            engine.clearFindInPage()
            if (findDialogPageInvalidation === pageInvalidation) findDialogPageInvalidation = null
        }
        dialog.setOnShowListener {
            queryInput.requestFocus()
            (getSystemService(INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
                ?.showSoftInput(queryInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
        dialog.show()
    }

    private fun showAiKeyManager() {
        val providers = AiProvider.values()
        AlertDialog.Builder(this).setTitle("Choose AI provider")
            .setItems(providers.map { it.label }.toTypedArray()) { _, index -> showAiKeyPrompt(providers[index]) }
            .setNegativeButton("Close", null).show()
    }

    private fun showAiKeyPrompt(provider: AiProvider) {
        val input = EditText(this).apply {
            hint = "Paste ${provider.label} API key"
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val store = AiCredentialStore(this)
        val exists = store.hasKey(provider)
        fun persistSecret(secret: CharArray) {
            try {
                runCatching { store.saveKey(provider, secret) }
                    .onSuccess { Toast.makeText(this, "${provider.label} key saved securely. It will be checked on your next request.", Toast.LENGTH_LONG).show() }
                    .onFailure { Toast.makeText(this, it.message ?: "Could not save API key", Toast.LENGTH_LONG).show() }
            } finally {
                secret.fill('\u0000')
            }
        }
        AlertDialog.Builder(this).setTitle("${provider.label} API key")
            .setMessage(
                "Nova encrypts this key with Android Keystore on this device and sends it only to ${provider.label}. " +
                    if (exists) "Your current key stays active unless you confirm replacement." else "Nova does not upload it to Nova servers."
            )
            .setView(input)
            .setPositiveButton(if (exists) "Replace key" else "Save key") { _, _ ->
                val secret = input.text.toString().trim().toCharArray()
                input.text.clear()
                if (exists) {
                    AlertDialog.Builder(this)
                        .setTitle("Replace ${provider.label} key?")
                        .setMessage("The existing encrypted key will remain active unless you confirm. The new key is never displayed again.")
                        .setPositiveButton("Replace") { _, _ -> persistSecret(secret) }
                        .setNegativeButton("Keep current key") { _, _ -> secret.fill('\u0000') }
                        .setOnCancelListener { secret.fill('\u0000') }
                        .show()
                } else {
                    persistSecret(secret)
                }
            }
            .setNeutralButton(if (exists) "Remove key" else "Cancel") { _, _ ->
                if (exists) {
                    store.removeKey(provider)
                    Toast.makeText(this, "${provider.label} key removed", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Close", null).show()
    }

    private fun prepareAiAttachments(uris: List<Uri>): List<AiAttachment> {
        val output = mutableListOf<AiAttachment>()
        uris.take(8).forEach { uri -> runCatching {
            val name = uri.lastPathSegment?.substringAfterLast('/')?.take(80)?.ifBlank { null } ?: "Attachment"
            val mime = contentResolver.getType(uri).orEmpty()
            if (mime == "application/pdf") {
                val fd = contentResolver.openFileDescriptor(uri, "r") ?: error("Could not open PDF.")
                fd.use { descriptor ->
                    require(descriptor.statSize < 0 || descriptor.statSize <= 20L * 1024 * 1024) { "PDF exceeds 20 MB." }
                    PdfRenderer(descriptor).use { pdf ->
                    for (index in 0 until minOf(pdf.pageCount, 8 - output.size)) pdf.openPage(index).use { page ->
                        val scale = minOf(1.5f, 1400f / maxOf(page.width, page.height).toFloat())
                        val bitmap = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                        Canvas(bitmap).drawColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY); output += encodeAiBitmap(bitmap, "$name · page ${index + 1}")
                    }
                } }
            } else if (mime.startsWith("image/")) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Unsupported image." }
                val sample = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / 1800)
                val bitmap = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: error("Could not read image.")
                output += encodeAiBitmap(bitmap, name)
            }
        }.onFailure { error -> runOnUiThread { Toast.makeText(this, error.message ?: "Attachment failed", Toast.LENGTH_LONG).show() } } }
        return output.take(8)
    }
    private fun encodeAiBitmap(source: Bitmap, name: String): AiAttachment {
        val factor = minOf(1f, 1400f / maxOf(source.width, source.height).toFloat())
        val width = (source.width * factor).toInt().coerceAtLeast(1)
        val height = (source.height * factor).toInt().coerceAtLeast(1)
        val opaque = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(opaque).apply {
            drawColor(Color.WHITE)
            drawBitmap(source, null, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        val bytes = ByteArrayOutputStream().use { stream -> check(opaque.compress(Bitmap.CompressFormat.JPEG, 78, stream)); stream.toByteArray() }
        opaque.recycle()
        source.recycle()
        require(bytes.size <= 4 * 1024 * 1024) { "Compressed attachment exceeds 4 MB." }
        return AiAttachment("image/jpeg", Base64.encodeToString(bytes, Base64.NO_WRAP), name.take(100))
    }

    private fun showAiAssistant() {
        val tab = tabManager.active() ?: return
        val conversations = aiConversations
        val memoryRepository = AiPersistentMemoryRepository(this)
        val providerSettings = AiProviderSettings(this)
        val credentials = AiCredentialStore(this)
        val providers = AiProvider.values().toList()
        val savedSettings = settings.read()
        var darkMode = savedSettings.darkMode
        var incognito = tab.mode != TabMode.NORMAL || aiTemporaryChatTabs.contains(tab.id)
        var persistentHistory = tab.mode == TabMode.NORMAL && !incognito
        var autoModel = true
        val dialog = android.app.Dialog(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val bodyFrame = FrameLayout(this)
        val mainPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(8))
        }
        lateinit var composer: LinearLayout
        val settingsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(8))
            visibility = View.GONE
        }
        val settingsScroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        val transcript = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(8), dp(2), dp(12))
        }
        val transcriptScroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(transcript, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val providerSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, providers.map { it.label })
            setSelection(providers.indexOf(providerSettings.provider()).coerceAtLeast(0))
        }
        val modelInput = EditText(this).apply {
            hint = "Provider model ID"
            isSingleLine = true
            setText(providerSettings.model(providers[providerSpinner.selectedItemPosition]))
        }
        val messageInput = EditText(this).apply {
            hint = "Message Nova..."
            minLines = 1
            maxLines = 5
            textSize = 16f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(183, 174, 199))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val quickActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val cancelButton = Button(this).apply {
            text = "Cancel request"
            isAllCaps = false
            isEnabled = false
            visibility = View.GONE
        }
        var selectedProvider = providerSettings.provider()
        var modelButton: TextView? = null
        var historyExpanded = false
        var historyList: LinearLayout? = null
        var lastFailedPrompt: String? = null
        var lastFailedProvider: AiProvider? = null
        var lastFailedModel: String? = null
        var lastFailedHistory: List<AiMessage>? = null
        var retryAction: Button? = null
        var usageStatusView: TextView? = null
        var activeAgentRuntime: BrowserAgentRuntime? = null
        var activeAgentTaskId: String? = null
        var activeAgentCancelled: AtomicBoolean? = null
        var activeAgentPlanningCancellation: AiRequestCancellation? = null

        fun cancelActiveBrowserAgent() {
            activeAgentCancelled?.set(true)
            activeAgentPlanningCancellation?.cancel()
            activeAgentTaskId?.let { taskId -> activeAgentRuntime?.cancelTask(taskId) }
        }

        fun colors(): IntArray = if (darkMode) intArrayOf(
            Color.rgb(17, 16, 24), Color.rgb(29, 26, 39), Color.rgb(40, 36, 52),
            Color.WHITE, Color.rgb(177, 168, 190), Color.rgb(57, 51, 69), Color.rgb(167, 139, 250)
        ) else intArrayOf(
            Color.rgb(247, 246, 251), Color.WHITE, Color.rgb(240, 237, 247),
            Color.rgb(33, 27, 44), Color.rgb(116, 107, 128), Color.rgb(228, 223, 236), Color.rgb(109, 75, 195)
        )
        fun rounded(color: Int, radius: Int = 16, stroke: Int = 0): android.graphics.drawable.GradientDrawable =
            android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = dp(radius).toFloat()
                setColor(color)
                if (stroke != 0) setStroke(dp(1), stroke)
            }
        fun label(value: String, size: Float = 14f, color: Int = colors()[3], bold: Boolean = false): TextView =
            TextView(this).apply {
                text = value
                textSize = size
                setTextColor(color)
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
        fun chip(value: String, onClick: () -> Unit): TextView = TextView(this).apply {
            text = value
            textSize = 12f
            setTextColor(if (darkMode) Color.rgb(225, 211, 255) else Color.rgb(91, 56, 151))
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = rounded(if (darkMode) Color.rgb(56, 42, 81) else Color.rgb(238, 229, 255), 18)
            setOnClickListener { onClick() }
        }
        fun headerButton(symbol: String, onClick: () -> Unit, crossed: Boolean = false, active: Boolean = false): View {
            val frame = FrameLayout(this)
            frame.background = rounded(if (active) Color.rgb(112, 71, 168) else if (darkMode) Color.rgb(56, 42, 81) else Color.rgb(238, 229, 255), 12)
            val glyph = TextView(this).apply {
                text = symbol
                textSize = 23f
                gravity = Gravity.CENTER
                setTextColor(if (active) Color.WHITE else if (darkMode) Color.rgb(216, 197, 255) else Color.rgb(104, 65, 165))
            }
            frame.addView(glyph, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            if (crossed) {
                val slash = View(this).apply {
                    background = rounded(if (active) Color.WHITE else if (darkMode) Color.rgb(216, 197, 255) else Color.rgb(104, 65, 165), 2)
                    rotation = -42f
                }
                frame.addView(slash, FrameLayout.LayoutParams(dp(25), dp(2), Gravity.CENTER))
            }
            frame.layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { setMargins(dp(3), 0, dp(3), 0) }
            frame.setOnClickListener { onClick() }
            return frame
        }
        fun updatePersistentMode() {
            persistentHistory = tab.mode == TabMode.NORMAL && !incognito
        }
        fun addSettingRow(title: String, description: String, checked: Boolean, changed: (Boolean) -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(7), dp(4), dp(7))
            }
            val textColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            textColumn.addView(label(title, 14f, colors()[3], true))
            textColumn.addView(label(description, 11f, colors()[4]))
            row.addView(textColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val toggle = Switch(this).apply {
                isChecked = checked
                setOnCheckedChangeListener { _, value -> changed(value) }
                buttonTintList = android.content.res.ColorStateList.valueOf(colors()[6])
            }
            row.addView(toggle)
            settingsPanel.addView(row)
        }
        fun addDivider(parent: LinearLayout) {
            parent.addView(View(this).apply { setBackgroundColor(colors()[5]) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { topMargin = dp(7); bottomMargin = dp(7) })
        }
        fun renderConversation() {
            transcript.removeAllViews()
            val messages = conversations.messages(tab.id, persistentHistory)
            if (messages.isEmpty()) {
                val welcome = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(8), dp(30), dp(8), dp(24))
                }
                val spark = label("✦", 36f, colors()[6], true).apply { gravity = Gravity.CENTER }
                welcome.addView(spark)
                welcome.addView(label("What can I help with?", 23f, colors()[3], true).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(4)) })
                welcome.addView(label("Ask anything, explore ideas, or build something.", 13f, colors()[4]).apply { gravity = Gravity.CENTER })
                transcript.addView(welcome)
                val suggestions = listOf("Brainstorm ideas" to "Explore possibilities", "Write something" to "Draft and improve text", "Write code" to "Build and debug projects", "Learn something" to "Understand new topics")
                suggestions.chunked(2).forEach { pair ->
                    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    pair.forEach { (title, subtitle) ->
                        val card = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(dp(12), dp(12), dp(12), dp(12))
                            background = rounded(colors()[1], 14, colors()[5])
                            addView(label("✧  $title", 13f, colors()[3], true))
                            addView(label(subtitle, 11f, colors()[4]).apply { setPadding(0, dp(5), 0, 0) })
                            setOnClickListener { messageInput.setText(title); messageInput.setSelection(messageInput.text.length); messageInput.requestFocus() }
                        }
                        row.addView(card, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), dp(4), dp(3), dp(4)) })
                    }
                    transcript.addView(row)
                }
            } else {
                messages.forEach { message ->
                    val userMessage = message.role == "user"
                    val bubble = TextView(this).apply {
                        text = message.content
                        textSize = 14f
                        setTextColor(colors()[3])
                        setPadding(dp(13), dp(10), dp(13), dp(10))
                        background = rounded(if (userMessage) if (darkMode) Color.rgb(59, 44, 89) else Color.rgb(233, 221, 251) else colors()[1], 16, if (userMessage) 0 else colors()[5])
                    }
                    val line = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = if (userMessage) Gravity.END else Gravity.START
                        setPadding(0, dp(5), 0, dp(5))
                    }
                    if (!userMessage) line.addView(label("Nova · ${selectedProvider.label} · ${providerSettings.model(selectedProvider)}", 11f, colors()[4], true).apply { setPadding(dp(3), 0, 0, dp(4)) })
                    line.addView(bubble, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { width = (resources.displayMetrics.widthPixels * 0.78f).toInt() })
                    transcript.addView(line)
                }
            }
            transcriptScroll.post { transcriptScroll.fullScroll(View.FOCUS_DOWN) }
        }

        fun showProviderPicker() {
            val choices = arrayOf("Auto · ${providerSettings.provider().label}") + providers.map { "${it.label} · ${it.defaultModel}" }
            AlertDialog.Builder(this).setTitle("Choose a model")
                .setItems(choices) { _, index ->
                    if (index == 0) {
                        autoModel = true
                        selectedProvider = providerSettings.provider()
                    } else {
                        autoModel = false
                        selectedProvider = providers[index - 1]
                        providerSettings.save(selectedProvider, providerSettings.model(selectedProvider))
                    }
                    providerSpinner.setSelection(providers.indexOf(selectedProvider).coerceAtLeast(0))
                    modelInput.setText(providerSettings.model(selectedProvider))
                    modelButton?.text = if (autoModel) "Auto" else selectedProvider.label
                    renderConversation()
                }
                .setNegativeButton("Edit model ID") { _, _ ->
                    val edit = EditText(this).apply {
                        setText(providerSettings.model(selectedProvider))
                        hint = "Provider model ID"
                        isSingleLine = true
                    }
                    AlertDialog.Builder(this).setTitle("${selectedProvider.label} model")
                        .setView(edit)
                        .setPositiveButton("Save") { _, _ ->
                            providerSettings.save(selectedProvider, edit.text.toString())
                            modelInput.setText(providerSettings.model(selectedProvider))
                            renderConversation()
                        }.setNegativeButton("Cancel", null).show()
                }.show()
        }
        fun currentProvider(): AiProvider = providers.getOrElse(providerSpinner.selectedItemPosition) { selectedProvider }
        fun discoverProviderModels() {
            if (tab.mode == TabMode.GUEST) { Toast.makeText(this, "Model discovery is blocked in Guest until provider requests use its verified Tor route.", Toast.LENGTH_LONG).show(); return }
            val provider = currentProvider(); val key = credentials.getKey(provider)
            if (key == null) { showAiKeyPrompt(provider); return }
            usageStatusView?.text = "Discovering ${provider.label} models…"; usageStatusView?.visibility = View.VISIBLE
            aiExecutor.execute {
                val result = runCatching { AiProviderModelDiscovery.discover(provider, key) }
                runOnUiThread {
                    if (!dialog.isShowing) return@runOnUiThread
                    result.onSuccess { models ->
                        usageStatusView?.visibility = View.GONE
                        AlertDialog.Builder(this@MainActivity).setTitle("${provider.label} models").setItems(models.toTypedArray()) { _, index ->
                            val model = models[index]; providerSettings.save(provider, model); selectedProvider = provider
                            providerSpinner.setSelection(providers.indexOf(provider).coerceAtLeast(0)); modelInput.setText(model); autoModel = false
                        }.setNegativeButton("Close", null).show()
                    }.onFailure { usageStatusView?.text = it.message ?: "Model discovery failed."; usageStatusView?.visibility = View.VISIBLE }
                }
            }
        }

        fun runBrowserAgentPrompt(cleanPrompt: String) {
            // A new agent exchange supersedes any failed ordinary-chat turn. Keeping
            // its retry available could append an older answer after this exchange.
            lastFailedPrompt = null
            lastFailedProvider = null
            lastFailedModel = null
            lastFailedHistory = null
            retryAction?.visibility = View.GONE
            val currentTab = tabManager.find(tab.id)
            val agentEngine = engines[tab.id]
            if (tab.mode == TabMode.GUEST) {
                conversations.append(tab.id, AiMessage("user", cleanPrompt), persistentHistory)
                conversations.append(tab.id, AiMessage("assistant", "Browser actions are unavailable in Guest mode until the AI provider connection itself can be routed through Tor. No browser action was started."), persistentHistory)
                renderConversation()
                AiConversationGenerationRegistry.inFlightTabs.remove(tab.id)
                return
            }
            if (currentTab == null || tabManager.activeTabId != tab.id || agentEngine == null || browser !== agentEngine) {
                conversations.append(tab.id, AiMessage("user", cleanPrompt), persistentHistory)
                conversations.append(tab.id, AiMessage("assistant", "The selected tab or browser engine is no longer active. Reopen Nova AI and try again."), persistentHistory)
                renderConversation()
                AiConversationGenerationRegistry.inFlightTabs.remove(tab.id)
                return
            }

            val provider = currentProvider()
            val model = modelInput.text.toString().trim().take(120).ifBlank { provider.defaultModel }
            providerSettings.save(provider, model)
            conversations.append(tab.id, AiMessage("user", cleanPrompt), persistentHistory)
            renderConversation()
            messageInput.text.clear()
            val expectedGeneration = aiGeneration(tab.id)
            val runtime = BrowserAgentRuntimeFactory.create(
                context = this@MainActivity,
                tabId = tab.id,
                mode = tab.mode,
                engine = agentEngine,
                isCurrentTarget = {
                    tabManager.activeTabId == tab.id && tabManager.find(tab.id) != null &&
                        browser === agentEngine && engines[tab.id] === agentEngine
                },
                isOneVpnEnabled = { settings.read().oneVpnEnabled },
                searchUrlForQuery = { query ->
                    settings.read().searchProvider.template + URLEncoder.encode(query, "UTF-8")
                },
                isNavigationAllowed = { url ->
                    val route = BrowserNetworkRoutingPolicy.select(
                        tab.mode, settings.read().oneVpnEnabled, if (tab.engineOverride) tab.engine else null
                    ).route
                    !BrowserNetworkRoutingPolicy.blocksLoopbackDestination(route, url)
                },
                onDesktopModeChanged = { enabled ->
                    if (tabManager.activeTabId == tab.id && browser === agentEngine) desktopMode = enabled
                },
                downloadFile = { url, title, actionContext, cancellation ->
                    val result = java.util.concurrent.atomic.AtomicReference<com.nova.browser.ai.BrowserAgentActionResult?>(null)
                    val latch = java.util.concurrent.CountDownLatch(1)
                    // 0=waiting for UI validation, 1=queued, 2=revalidating, 3=enqueue authorized, 4=finished, 5=abandoned.
                    val dispatchState = java.util.concurrent.atomic.AtomicInteger(0)
                    fun currentTargetReason(): String? {
                        val targetStillCurrent = !isFinishing && !isDestroyed && !cancellation.isCancelled() && actionContext.mode == TabMode.NORMAL &&
                            actionContext.tabId == tab.id && actionContext.engineIdentity === agentEngine &&
                            agentEngine.documentGeneration == actionContext.documentGeneration &&
                            tabManager.activeTabId == tab.id && tabManager.find(tab.id) != null &&
                            browser === agentEngine && engines[tab.id] === agentEngine
                        return if (targetStillCurrent) com.nova.browser.ai.BrowserAgentDownloadPolicy.rejectionReason(
                            actionContext.mode, settings.read().oneVpnEnabled, url
                        ) else "The active tab, engine or document changed before the download started."
                    }
                    runOnUiThread {
                        val reason = currentTargetReason()
                        if (reason != null) {
                            result.set(com.nova.browser.ai.BrowserAgentActionResult(false, reason, mapOf("outcome" to "not_started")))
                            dispatchState.set(4)
                            latch.countDown()
                        } else if (!dispatchState.compareAndSet(0, 1)) {
                            result.set(com.nova.browser.ai.BrowserAgentActionResult(false, "The download dispatch was cancelled before it started.", mapOf("outcome" to "not_started")))
                            dispatchState.set(4)
                            latch.countDown()
                        } else {
                            val downloadTitle = title.ifBlank { Uri.parse(url).lastPathSegment?.takeIf { it.isNotBlank() } ?: "Nova download" }
                            try {
                                agentDownloadExecutor.execute {
                                    if (cancellation.isCancelled() || !dispatchState.compareAndSet(1, 2)) {
                                        result.set(com.nova.browser.ai.BrowserAgentActionResult(false,
                                            "The download was cancelled before Android Downloads accepted it.", mapOf("outcome" to "not_started")))
                                        dispatchState.compareAndSet(1, 4)
                                    } else {
                                        val latestReason = java.util.concurrent.atomic.AtomicReference<String?>(null)
                                        val validationLatch = java.util.concurrent.CountDownLatch(1)
                                        runOnUiThread {
                                            latestReason.set(currentTargetReason())
                                            validationLatch.countDown()
                                        }
                                        val validated = try { validationLatch.await(5, java.util.concurrent.TimeUnit.SECONDS) } catch (_: InterruptedException) {
                                            Thread.currentThread().interrupt()
                                            false
                                        }
                                        if (!validated || latestReason.get() != null || cancellation.isCancelled() || !dispatchState.compareAndSet(2, 3)) {
                                            result.set(com.nova.browser.ai.BrowserAgentActionResult(false,
                                                latestReason.get() ?: "The download was cancelled or its target changed before dispatch.", mapOf("outcome" to "not_started")))
                                            dispatchState.compareAndSet(2, 4)
                                        } else if (cancellation.isCancelled() || dispatchState.get() != 3) {
                                            result.set(com.nova.browser.ai.BrowserAgentActionResult(false,
                                                "The download was cancelled before Android Downloads accepted it.", mapOf("outcome" to "not_started")))
                                            dispatchState.compareAndSet(3, 4)
                                        } else {
                                            val downloadId = runCatching { downloads.enqueue(url, downloadTitle) }.getOrNull()
                                            result.set(if (downloadId != null)
                                                com.nova.browser.ai.BrowserAgentActionResult(true, "The download was added to Android Downloads.", mapOf("downloadId" to downloadId.toString()))
                                            else com.nova.browser.ai.BrowserAgentActionResult(false,
                                                "Android Download Manager did not confirm the request. Check Downloads before retrying.", mapOf("outcome" to "unknown")))
                                            dispatchState.compareAndSet(3, 4)
                                        }
                                    }
                                    latch.countDown()
                                }
                            } catch (_: java.util.concurrent.RejectedExecutionException) {
                                dispatchState.set(4)
                                result.set(com.nova.browser.ai.BrowserAgentActionResult(false, "Nova could not queue the download.", mapOf("outcome" to "not_started")))
                                latch.countDown()
                            }
                        }
                    }
                    val completed = try { latch.await(10, java.util.concurrent.TimeUnit.SECONDS) } catch (_: InterruptedException) {
                        val previous = dispatchState.getAndSet(5)
                        result.set(com.nova.browser.ai.BrowserAgentActionResult(false,
                            "The download dispatch was interrupted. Check Downloads before retrying.", mapOf("outcome" to if (previous >= 3) "unknown" else "not_started")))
                        Thread.currentThread().interrupt()
                        false
                    }
                    if (!completed) {
                        val previous = dispatchState.getAndSet(5)
                        if (previous != 4) result.set(com.nova.browser.ai.BrowserAgentActionResult(false,
                            "The download dispatch timed out. Check Downloads before retrying.", mapOf("outcome" to if (previous >= 3) "unknown" else "not_started")))
                    }
                    result.get() ?: com.nova.browser.ai.BrowserAgentActionResult(false, "Nova received no download result.", mapOf("outcome" to "unknown"))
                },
                appControl = com.nova.browser.ai.BrowserAgentAppControlApi { action, actionContext ->
                    if (actionContext.mode != TabMode.NORMAL || actionContext.tabId.isNullOrBlank()) {
                        com.nova.browser.ai.BrowserAgentActionResult(false, "Tab, settings and bookmark controls are available only in Normal mode.")
                    } else when (action.type) {
                        com.nova.browser.ai.BrowserAgentActionType.OPEN_TAB -> {
                            val targetUrl = action.arguments["url"].orEmpty().trim()
                            val validUrl = runCatching { java.net.URI(targetUrl).let {
                                it.scheme?.lowercase() in setOf("http", "https") && !it.host.isNullOrBlank() && it.rawUserInfo == null
                            } }.getOrDefault(false)
                            if (!validUrl) com.nova.browser.ai.BrowserAgentActionResult(false, "A new tab requires a valid HTTP(S) address without credentials.")
                            else if (!tabManager.canCreate(TabMode.NORMAL)) com.nova.browser.ai.BrowserAgentActionResult(false, "The normal-tab limit has been reached.")
                            else runCatching {
                                val previousActive = tabManager.activeTabId
                                val created = tabManager.create(TabMode.NORMAL, targetUrl, action.arguments["title"].orEmpty().ifBlank { "New tab" })
                                previousActive?.let { tabManager.select(it) }
                                tabManager.setWorkspace(created.id, activeWorkspace)
                                persistTabs(); updateTabCount()
                                com.nova.browser.ai.BrowserAgentActionResult(true, "Opened a background tab: ${created.title}", mapOf("tabUrl" to created.url))
                            }.getOrElse { com.nova.browser.ai.BrowserAgentActionResult(false, it.message ?: "Could not open a new tab.") }
                        }
                        com.nova.browser.ai.BrowserAgentActionType.CLOSE_TAB,
                        com.nova.browser.ai.BrowserAgentActionType.SELECT_TAB -> {
                            val url = action.arguments["url"]?.trim().orEmpty()
                            val title = action.arguments["title"]?.trim().orEmpty()
                            if ((url.isBlank()) == (title.isBlank())) {
                                com.nova.browser.ai.BrowserAgentActionResult(false, "Specify exactly one tab URL or title.")
                            } else {
                                val matches = tabManager.normalTabs().filter { tab ->
                                    tab.id != actionContext.tabId && if (url.isNotBlank()) tab.url == url else tab.title.equals(title, true)
                                }
                                if (matches.size != 1) com.nova.browser.ai.BrowserAgentActionResult(false, if (matches.isEmpty()) "No matching inactive Normal tab was found." else "More than one tab matches. Use its exact URL.")
                                else if (action.type == com.nova.browser.ai.BrowserAgentActionType.CLOSE_TAB) {
                                    val closingId = matches.single().id
                                    if (closeTab(closingId)) com.nova.browser.ai.BrowserAgentActionResult(true, "Closed the matching background tab.")
                                    else com.nova.browser.ai.BrowserAgentActionResult(false, "Nova kept the tab because its engine could not close safely.")
                                } else if (selectTab(matches.single().id)) {
                                    com.nova.browser.ai.BrowserAgentActionResult(true, "Selected the matching tab. The browser task is now complete.")
                                } else com.nova.browser.ai.BrowserAgentActionResult(false, "Nova could not safely select that tab.")
                            }
                        }
                        com.nova.browser.ai.BrowserAgentActionType.SET_BROWSER_SETTING -> {
                            val name = action.arguments["name"].orEmpty().trim()
                            val value = action.arguments["value"].orEmpty().trim()
                            when (name) {
                                "searchProvider" -> {
                                    val provider = com.nova.browser.data.SearchProvider.entries.firstOrNull { it.name.equals(value, true) }
                                    if (provider == null) com.nova.browser.ai.BrowserAgentActionResult(false, "Unsupported search provider.")
                                    else runCatching { settings.update { it.copy(searchProvider = provider) } }
                                        .fold(
                                            {
                                                providerButton.text = provider.label.take(3).uppercase()
                                                if (currentUrl == NOVA_HOME_URL) navigate(NOVA_HOME_URL)
                                                com.nova.browser.ai.BrowserAgentActionResult(true, "Updated the search provider. The Nova home search is ready to use it.")
                                            },
                                            { com.nova.browser.ai.BrowserAgentActionResult(false, it.message ?: "Could not save the search provider.") }
                                        )
                                }
                                "homePage" -> {
                                    val safe = value == "nova://home" || runCatching { java.net.URI(value).let {
                                        it.scheme?.lowercase() in setOf("http", "https") && !it.host.isNullOrBlank() && it.rawUserInfo == null
                                    } }.getOrDefault(false)
                                    if (!safe) com.nova.browser.ai.BrowserAgentActionResult(false, "The home page must be nova://home or a valid HTTP(S) URL.")
                                    else runCatching { settings.update { it.copy(homePage = value) } }
                                        .fold(
                                            { com.nova.browser.ai.BrowserAgentActionResult(true, "Updated the home page for future tabs.") },
                                            { com.nova.browser.ai.BrowserAgentActionResult(false, it.message ?: "Could not save the home page.") }
                                        )
                                }
                                else -> com.nova.browser.ai.BrowserAgentActionResult(false, "Only the search provider and home page can be changed by the agent.")
                            }
                        }
                        com.nova.browser.ai.BrowserAgentActionType.ADD_BOOKMARK -> {
                            val current = tabManager.find(actionContext.tabId)
                            val saved = current?.let { bookmarks.add(it.url, it.title) }
                            if (saved != null) com.nova.browser.ai.BrowserAgentActionResult(true, "Bookmarked ${saved.title}.")
                            else com.nova.browser.ai.BrowserAgentActionResult(false, "The current page cannot be bookmarked because it is not a valid HTTP(S) page.")
                        }
                        else -> com.nova.browser.ai.BrowserAgentActionResult(false, "Unsupported app-level browser action.")
                    }
                }
            )
            val cancelled = AtomicBoolean(false)
            val planningCancellation = AiRequestCancellation()
            activeAgentRuntime = runtime
            activeAgentTaskId = null
            activeAgentCancelled = cancelled
            activeAgentPlanningCancellation = planningCancellation
            activeBrowserAgentCancellations[tab.id] = { cancelActiveBrowserAgent() }
            cancelButton.isEnabled = true
            cancelButton.visibility = View.VISIBLE
            status.text = "Nova · Planning browser actions…"
            val taskId = java.util.concurrent.atomic.AtomicReference<String?>(null)
            val completedActions = mutableListOf<String>()
            val extractedPageResults = mutableListOf<com.nova.browser.ai.BrowserAgentResearchSource>()
            var taskInstruction = BrowserAgentRequestIntent.instruction(cleanPrompt)

            fun captureExtractedPage(gate: BrowserAgentStepGate) {
                val text = gate.result?.details?.get("untrustedPageText")?.takeIf { it.isNotBlank() } ?: return
                val sourceUrl = tabManager.find(tab.id)?.url?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                    ?: tab.url
                val source = com.nova.browser.ai.BrowserAgentResearchSource(sourceUrl, text.take(16_000))
                val existingSource = extractedPageResults.indexOfFirst { it.url == source.url }
                if (existingSource >= 0) extractedPageResults[existingSource] = source
                else extractedPageResults += source
                taskId.get()?.let { runtime.recordResearchSource(it, source) }
            }

            fun finishAgent(message: String) {
                if (dialog.isShowing && expectedGeneration == aiGeneration(tab.id)) {
                    conversations.append(tab.id, AiMessage("assistant", message), persistentHistory)
                    renderConversation()
                }
                if (activeAgentRuntime === runtime) {
                    activeAgentRuntime = null
                    activeAgentTaskId = null
                    activeAgentCancelled = null
                    activeAgentPlanningCancellation = null
                    activeBrowserAgentCancellations.remove(tab.id)
                }
                cancelButton.isEnabled = false
                cancelButton.visibility = View.GONE
                AiConversationGenerationRegistry.inFlightTabs.remove(tab.id)
            }

            fun showAgentGate(gate: BrowserAgentStepGate) {
                if (cancelled.get()) {
                    val result = gate.result
                    val message = when {
                        result?.details?.get("outcome") == "unknown" -> "Browser task cancelled. The last action may have taken effect, but Nova did not receive confirmation. Check the page before retrying. No further actions will run."
                        result?.details?.get("outcome") == "not_started" -> "Browser task cancelled before the last action was dispatched. No further actions will run."
                        result?.succeeded == true -> "Browser task cancelled after the last action completed. No further actions will run."
                        result != null -> "Browser task cancelled. The last action did not report success: ${result.message} No further actions will run."
                        else -> "Browser task cancelled. No further browser actions were run."
                    }
                    finishAgent(message)
                    return
                }
                if (!dialog.isShowing || expectedGeneration != aiGeneration(tab.id)) {
                    taskId.get()?.let { runtime.cancelTask(it) }
                    finishAgent("Browser task stopped because the assistant session changed.")
                    return
                }
                when (gate.status) {
                    BrowserAgentGateStatus.NEEDS_CONFIRMATION -> {
                        val stepNumber = (gate.task?.nextStepIndex ?: 0) + 1
                        val totalSteps = gate.task?.steps?.size ?: 0
                        status.text = "Nova · Waiting for approval ($stepNumber/$totalSteps)"
                        val action = gate.action
                        val token = gate.confirmationToken
                        val id = taskId.get()
                        if (action == null || token.isNullOrBlank() || id.isNullOrBlank()) {
                            finishAgent("Nova stopped because the action confirmation could not be verified.")
                            return
                        }
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("Allow this browser action?")
                            .setView(android.widget.ScrollView(this@MainActivity).apply {
                                isFillViewport = true
                                addView(android.widget.TextView(this@MainActivity).apply {
                                    text = formatAgentActionForConfirmation(action, tab.url)
                                    textSize = 14f
                                    setPadding(dp(20), dp(12), dp(20), dp(12))
                                }, ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                                ))
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT, dp(280)
                                )
                            })
                            .setPositiveButton("Allow once") { _, _ ->
                                if (cancelled.get()) {
                                    runtime.cancelTask(id)
                                    finishAgent("Browser task cancelled.")
                                } else aiExecutor.execute {
                                    val next = runtime.approveAndExecute(id, token)
                                    runOnUiThread { showAgentGate(next) }
                                }
                            }
                            .setNegativeButton("Stop task") { _, _ ->
                                runtime.rejectAndStop(id, token)
                                cancelled.set(true)
                                finishAgent("Stopped. No further browser actions were run.")
                            }
                            .setOnCancelListener {
                                runtime.rejectAndStop(id, token)
                                cancelled.set(true)
                                finishAgent("Stopped. No further browser actions were run.")
                            }
                            .show()
                    }
                    BrowserAgentGateStatus.ACTION_EXECUTED -> {
                        val description = gate.action?.description ?: gate.result?.message ?: "Browser action completed"
                        completedActions.add(description)
                        captureExtractedPage(gate)
                        status.text = "Nova · Completed ${gate.task?.nextStepIndex ?: completedActions.size}/${gate.task?.steps?.size ?: completedActions.size}: $description"
                        val id = taskId.get() ?: run {
                            finishAgent("Nova stopped because the task identifier was lost.")
                            return
                        }
                        aiExecutor.execute {
                            val next = runtime.prepareNextStep(id, NormalBrowserAgentPermission.BALANCED)
                            runOnUiThread { showAgentGate(next) }
                        }
                    }
                    BrowserAgentGateStatus.COMPLETED -> {
                        gate.action?.let { action -> completedActions.add(action.description) }
                        captureExtractedPage(gate)
                        val details = completedActions.joinToString("\n") { "• $it" }
                        val summary = if (details.isBlank()) "The browser task completed without requiring an action."
                            else "Completed browser actions:\n$details"
                        if (extractedPageResults.isEmpty()) {
                            finishAgent(summary)
                        } else {
                            val synthesisPrompt = com.nova.browser.ai.BrowserAgentResearchSynthesis.buildPrompt(
                                taskInstruction, extractedPageResults.toList()
                            )
                            val synthesisCancellation = AiRequestCancellation()
                            activeAgentPlanningCancellation = synthesisCancellation
                            status.text = "Nova · Comparing sources and preparing results…"
                            aiExecutor.execute {
                                val key = credentials.getKey(provider)
                                val synthesis = try {
                                    if (key == null) {
                                        Result.failure<String>(IllegalStateException("The selected provider key is no longer available."))
                                    } else {
                                        Result.success(AiProviderClient.complete(
                                            provider, model, key, listOf(AiMessage("user", synthesisPrompt)),
                                            cancellation = synthesisCancellation
                                        ))
                                    }
                                } catch (error: Exception) {
                                    Result.failure<String>(error)
                                } finally {
                                    key?.fill('\u0000')
                                }
                                runOnUiThread {
                                    if (cancelled.get() || synthesisCancellation.isCancelled) {
                                        finishAgent("Browser task cancelled while preparing the research results.")
                                    } else if (expectedGeneration != aiGeneration(tab.id)) {
                                        finishAgent("Browser task stopped because the assistant session changed.")
                                    } else {
                                        val answer = synthesis.getOrElse {
                                            val sources = extractedPageResults.take(com.nova.browser.ai.BrowserAgentResearchSynthesis.MAX_SOURCES)
                                                .joinToString("\n") { "• ${it.url}" }
                                            "Nova captured ${extractedPageResults.size.coerceAtMost(com.nova.browser.ai.BrowserAgentResearchSynthesis.MAX_SOURCES)} source(s), but could not prepare the final comparison: ${it.message ?: "AI synthesis failed."}\n\nSources:\n$sources"
                                        }
                                        finishAgent(summary + "\n\n" + answer)
                                    }
                                }
                            }
                        }
                    }
                    BrowserAgentGateStatus.NEEDS_CLARIFICATION ->
                        finishAgent("I need one detail before I can continue: ${gate.message ?: gate.task?.summary ?: "Please clarify the browser target."}")
                    BrowserAgentGateStatus.FAILED -> {
                        val result = gate.result
                        val message = if (result?.details?.get("outcome") == "unknown") {
                            "Browser task stopped. The last action may have taken effect, but Nova did not receive confirmation. Check the page before retrying."
                        } else "Browser task stopped: ${gate.message ?: gate.task?.failureMessage ?: "The action could not be completed."}"
                        val id = taskId.get()
                        if (result?.details?.get("outcome") == "not_started" && result.details["retryAllowed"] != "false" &&
                            !cancelled.get() && !id.isNullOrBlank()) {
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("Retry this action once?")
                                .setMessage("Nova confirmed that this action was not dispatched. It can be retried once. Sensitive actions will ask for approval again.")
                                .setPositiveButton("Retry once") { _, _ ->
                                    aiExecutor.execute {
                                        val retry = runtime.retryFailedAction(id)
                                        runOnUiThread { showAgentGate(retry) }
                                    }
                                }
                                .setNegativeButton("Stop task") { _, _ -> finishAgent(message) }
                                .setOnCancelListener { finishAgent(message) }
                                .show()
                        } else finishAgent(message)
                    }
                    BrowserAgentGateStatus.CANCELLED -> finishAgent("Browser task cancelled. No further actions will run.")
                    BrowserAgentGateStatus.INVALID_APPROVAL -> finishAgent("Nova rejected an expired or invalid approval. No action was run.")
                    BrowserAgentGateStatus.ACTION_IN_PROGRESS -> finishAgent("Nova stopped because another browser action was still running.")
                }
            }

            fun startFreshTask() { aiExecutor.execute {
                try {
                    if (cancelled.get() || planningCancellation.isCancelled) { runOnUiThread { finishAgent("Browser task cancelled during planning.") }; return@execute }
                    val task = runtime.startUserTask(taskInstruction, cancellation = planningCancellation)
                    taskId.set(task.id); activeAgentTaskId = task.id
                    if (cancelled.get()) { runtime.cancelTask(task.id); runOnUiThread { finishAgent("Browser task cancelled before the first action.") } }
                    else { val first = runtime.prepareNextStep(task.id, NormalBrowserAgentPermission.BALANCED); runOnUiThread { showAgentGate(first) } }
                } catch (error: Exception) { runOnUiThread { finishAgent("Could not plan browser task: ${error.message ?: "Planning failed."}") } }
            } }
            try { aiExecutor.execute {
                try {
                    if (cancelled.get() || planningCancellation.isCancelled) { runOnUiThread { finishAgent("Browser task cancelled during planning.") }; return@execute }
                    val restored = runtime.restoreCheckpoint()
                    if (restored == null) { startFreshTask(); return@execute }
                    runOnUiThread {
                        val uncertain = restored.status == BrowserAgentTaskStatus.FAILED
                        val message = if (uncertain) "The previous action may have taken effect. Nova will not replay it. Check the page before starting again.\n\n${restored.failureMessage.orEmpty()}"
                            else "Nova found a saved task: ${restored.summary}\nCompleted ${restored.completedActions.size} action(s). Nova will re-observe the page and rebuild the remaining plan before continuing."
                        val builder = AlertDialog.Builder(this@MainActivity).setTitle(if (uncertain) "Saved task needs a fresh start" else "Resume saved task?").setMessage(message)
                        if (!uncertain) builder.setPositiveButton("Resume") { _, _ ->
                            if (cancelled.get()) { finishAgent("Task cancelled before resume."); return@setPositiveButton }
                            taskId.set(restored.id); activeAgentTaskId = restored.id
                            taskInstruction = restored.userInstruction
                            extractedPageResults.clear()
                            extractedPageResults.addAll(restored.researchSources)
                            aiExecutor.execute { val gate = runtime.prepareNextStep(restored.id, NormalBrowserAgentPermission.BALANCED); runOnUiThread { showAgentGate(gate) } }
                        }
                        builder.setNegativeButton("Start new task") { _, _ -> runtime.cancelTask(restored.id); startFreshTask() }
                            .setOnCancelListener { finishAgent("Saved task remains available for later.") }.show()
                    }
                } catch (error: Exception) { runOnUiThread { finishAgent("Could not restore saved task: ${error.message ?: "Unknown error."}") } }
            } } catch (error: Exception) { finishAgent("Could not start browser task: ${error.message ?: "Unknown error."}") }
        }

        fun actionButton(title: String, click: () -> Unit): Button = Button(this).apply {
            text = title
            isAllCaps = false
            textSize = 11f
            setTextColor(if (darkMode) Color.rgb(225, 211, 255) else Color.rgb(91, 56, 151))
            background = rounded(if (darkMode) Color.rgb(56, 42, 81) else Color.rgb(238, 229, 255), 14)
            setPadding(dp(5), 0, dp(5), 0)
            setOnClickListener { click() }
            quickActions.addView(this, LinearLayout.LayoutParams(0, dp(38), 1f).apply { setMargins(dp(2), 0, dp(2), 0) })
        }

        fun runPrompt(
            prompt: String,
            pageContext: String? = null,
            expectedGeneration: Long = aiGeneration(tab.id),
            alreadyReserved: Boolean = false,
            pageRequest: PageSummaryRequest? = null,
            appendUserMessage: Boolean = true,
            providerOverride: AiProvider? = null,
            modelOverride: String? = null,
            historyOverride: List<AiMessage>? = null,
            attachments: List<AiAttachment> = emptyList()
        ) {
            if (!alreadyReserved && !AiConversationGenerationRegistry.inFlightTabs.add(tab.id)) {
                Toast.makeText(this, "Wait for the current Nova AI request to finish", Toast.LENGTH_SHORT).show()
                return
            }
            if (expectedGeneration != aiGeneration(tab.id)) {
                AiConversationGenerationRegistry.inFlightTabs.remove(tab.id)
                if (pendingPageSummaryRequest === pageRequest) pendingPageSummaryRequest = null
                return
            }
            if (attachments.isNotEmpty() && !AiProviderClient.supportsImageInput(providerOverride ?: currentProvider())) {
                Toast.makeText(this, "Choose ChatGPT, Claude or Gemini for image/PDF input.", Toast.LENGTH_LONG).show()
                AiConversationGenerationRegistry.inFlightTabs.remove(tab.id); return
            }
            val cleanPrompt = prompt.trim().take(8_000).ifBlank { if (attachments.isNotEmpty()) "Please analyze the attached image or document." else "" }
            if (cleanPrompt.isBlank()) {
                AiConversationGenerationRegistry.inFlightTabs.remove(tab.id)
                return
            }
            usageStatusView?.visibility = View.GONE
            if (pageRequest == null && isExplicitBrowserAgentRequest(cleanPrompt)) {
                if (attachments.isNotEmpty()) {
                    Toast.makeText(this, "Attachments are supported in AI chat, not browser-agent task execution yet.", Toast.LENGTH_LONG).show()
                    AiConversationGenerationRegistry.inFlightTabs.remove(tab.id); return
                }
                runBrowserAgentPrompt(cleanPrompt)
                return
            }
            val provider = providerOverride ?: currentProvider()
            val model = modelOverride ?: modelInput.text.toString().trim().take(120).ifBlank { provider.defaultModel }
            providerSettings.save(provider, model)
            val apiKey = credentials.getKey(provider)
            if (apiKey == null) {
                AiConversationGenerationRegistry.inFlightTabs.remove(tab.id)
                if (pendingPageSummaryRequest === pageRequest) pendingPageSummaryRequest = null
                showAiKeyPrompt(provider)
                Toast.makeText(this, "Add your ${provider.label} API key first", Toast.LENGTH_LONG).show()
                return
            }
            // A retry remains available until the request has passed reservation and credential checks.
            lastFailedPrompt = null
            lastFailedProvider = null
            lastFailedModel = null
            lastFailedHistory = null
            retryAction?.visibility = View.GONE
            if (appendUserMessage) {
                val attachmentLabel = if (attachments.isEmpty()) "" else attachments.joinToString(prefix = "\n[Attachments: ", postfix = "]") { it.displayName.take(80) }
                conversations.append(tab.id, AiMessage("user", cleanPrompt + attachmentLabel, attachments = attachments.take(8)), persistentHistory)
            }
            val cancellation = AiRequestCancellation()
            activeAiRequests.put(tab.id, cancellation)?.cancel()
            cancelButton.isEnabled = true
            cancelButton.visibility = View.VISIBLE
            val baseHistory = historyOverride ?: conversations.messages(tab.id, persistentHistory)
            val historySnapshot = if (attachments.isNotEmpty() && baseHistory.lastOrNull()?.role == "user")
                baseHistory.dropLast(1) + baseHistory.last().copy(attachments = attachments.take(8)) else baseHistory
            val memoryContext = if (tab.mode == TabMode.NORMAL && !incognito && persistentHistory) memoryRepository.memoryForPrompt() else null
            val requestContext = listOfNotNull(pageContext, memoryContext).joinToString("\n\n").ifBlank { null }
            renderConversation()
            messageInput.text.clear()
            try {
                aiExecutor.execute {
                    val result = try {
                        runCatching {
                            if (pageRequest != null && pendingPageSummaryRequest !== pageRequest) {
                                throw IllegalStateException("The page or tab changed before Nova sent the summary. Please try again.")
                            }
                            AiProviderClient.completeDetailed(provider, model, apiKey, historySnapshot, requestContext, cancellation)
                        }
                    } finally {
                        apiKey.fill('\u0000')
                    }
                    runOnUiThread {
                        activeAiRequests.remove(tab.id, cancellation)
                        cancelButton.isEnabled = false
                        cancelButton.visibility = View.GONE
                        if (expectedGeneration == aiGeneration(tab.id) && !cancellation.isCancelled) {
                            result.onSuccess { completion ->
                                conversations.append(tab.id, AiMessage("assistant", completion.answer), persistentHistory)
                                val usage = completion.usage?.summary()
                                usageStatusView?.text = usage?.let { "Usage · $it" }.orEmpty()
                                usageStatusView?.visibility = if (usage == null) View.GONE else View.VISIBLE
                                lastFailedPrompt = null
                                retryAction?.visibility = View.GONE
                            }
                        }
                        AiConversationGenerationRegistry.inFlightTabs.remove(tab.id)
                        if (pendingPageSummaryRequest === pageRequest) pendingPageSummaryRequest = null
                        if (dialog.isShowing) renderConversation()
                        if (!cancellation.isCancelled) result.exceptionOrNull()?.let { error ->
                            val providerError = error as? AiProviderException
                            if ((providerError?.retryable == true || providerError?.kind == AiFailureKind.AUTHENTICATION) && pageContext == null) {
                                lastFailedPrompt = cleanPrompt
                                lastFailedProvider = provider
                                lastFailedModel = model
                                lastFailedHistory = historySnapshot
                                retryAction?.visibility = View.VISIBLE
                            }
                            Toast.makeText(this, error.message ?: "AI request failed", Toast.LENGTH_LONG).show()
                            if (providerError?.kind == AiFailureKind.AUTHENTICATION) showAiKeyPrompt(provider)
                        }
                    }
                }
            } catch (error: Exception) {
                apiKey.fill('\u0000')
                activeAiRequests.remove(tab.id)?.cancel()
                cancelButton.isEnabled = false
                cancelButton.visibility = View.GONE
                AiConversationGenerationRegistry.inFlightTabs.remove(tab.id)
                if (pendingPageSummaryRequest === pageRequest) pendingPageSummaryRequest = null
                if (!appendUserMessage && pageContext == null) {
                    lastFailedPrompt = cleanPrompt
                    lastFailedProvider = provider
                    lastFailedModel = model
                    lastFailedHistory = historySnapshot
                    retryAction?.visibility = View.VISIBLE
                }
                Toast.makeText(this, error.message ?: "Could not start AI request", Toast.LENGTH_LONG).show()
            }
        }

        val headerMenu = headerButton("≡", {
            mainPanel.visibility = View.GONE
            settingsPanel.visibility = View.VISIBLE
            composer.visibility = View.GONE
            messageInput.clearFocus()
        })
        header.addView(headerMenu)
        val titleColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        titleColumn.addView(label("Nova", 18f, if (darkMode) Color.WHITE else Color.rgb(33, 27, 44), true).apply { gravity = Gravity.CENTER })
        titleColumn.addView(label("AI Assistant", 11f, colors()[4]).apply { gravity = Gravity.CENTER })
        header.addView(titleColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val eyeButton = headerButton("◉", {
            incognito = !incognito
            updatePersistentMode()
            dialog.dismiss()
            showAiAssistantWithTemporaryMode(tab.id, incognito)
        }, crossed = incognito, active = incognito)
        header.addView(eyeButton)
        header.addView(headerButton("×", { dialog.dismiss() }))

        val statusRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, dp(8)) }
        val statusLabel = label(if (incognito) "Incognito chat ON" else "Regular chat", 12f, if (darkMode) Color.WHITE else Color.rgb(33, 27, 44), true)
        statusLabel.background = rounded(if (darkMode) Color.rgb(40, 36, 52) else Color.rgb(237, 232, 245), 18)
        statusLabel.setPadding(dp(12), dp(6), dp(12), dp(6))
        statusRow.addView(statusLabel)
        statusRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        usageStatusView = label("", 10f, colors()[4]).apply { visibility = View.GONE }
        statusRow.addView(usageStatusView)
        statusRow.addView(label(if (incognito) "Not saved to history" else "Chat history enabled", 10f, colors()[4]))
        mainPanel.addView(statusRow)
        mainPanel.addView(transcriptScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        mainPanel.addView(quickActions)
        actionButton("Summarize page") { /* wired below after runPrompt is defined */ }
        actionButton("API key") { showAiKeyPrompt(currentProvider()) }
        retryAction = actionButton("Retry last") {
            val retryPrompt = lastFailedPrompt
            val retryProvider = lastFailedProvider
            val retryModel = lastFailedModel
            val retryHistory = lastFailedHistory
            if (retryPrompt != null && retryProvider != null && retryModel != null && retryHistory != null) {
                if (currentProvider() != retryProvider) {
                    Toast.makeText(this, "Retrying with " + retryProvider.label + ", the provider used for the failed request", Toast.LENGTH_LONG).show()
                }
                runPrompt(
                    retryPrompt,
                    appendUserMessage = false,
                    providerOverride = retryProvider,
                    modelOverride = retryModel,
                    historyOverride = retryHistory
                )
            }
        }.apply { visibility = View.GONE }
        actionButton("Clear chat") {
            cancelActiveBrowserAgent()
            activeAiRequests[tab.id]?.cancel()
            AiConversationGenerationRegistry.invalidate(tab.id)
            if (pendingPageSummaryRequest?.tabId == tab.id) pendingPageSummaryRequest = null
            lastFailedPrompt = null
            lastFailedProvider = null
            lastFailedModel = null
            lastFailedHistory = null
            retryAction?.visibility = View.GONE
            usageStatusView?.visibility = View.GONE
            conversations.clear(tab.id, persistentHistory)
            renderConversation()
        }

        val settingsHeader = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        settingsHeader.addView(label("Quick Settings", 19f, colors()[3], true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        settingsHeader.addView(headerButton("×", {
            settingsPanel.visibility = View.GONE
            mainPanel.visibility = View.VISIBLE
            composer.visibility = View.VISIBLE
        }))
        settingsPanel.addView(settingsHeader)
        val newChat = chip("＋  New chat") {
            cancelActiveBrowserAgent()
            activeAiRequests[tab.id]?.cancel()
            AiConversationGenerationRegistry.invalidate(tab.id)
            lastFailedPrompt = null
            lastFailedProvider = null
            lastFailedModel = null
            lastFailedHistory = null
            retryAction?.visibility = View.GONE
            usageStatusView?.visibility = View.GONE
            conversations.clear(tab.id, persistentHistory)
            settingsPanel.visibility = View.GONE
            mainPanel.visibility = View.VISIBLE
            composer.visibility = View.VISIBLE
            renderConversation()
        }
        settingsPanel.addView(newChat, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)).apply { topMargin = dp(12) })
        val historyToggle = chip("Chat history  ›") { historyExpanded = !historyExpanded; historyList?.visibility = if (historyExpanded) View.VISIBLE else View.GONE }
        settingsPanel.addView(historyToggle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)).apply { topMargin = dp(6) })
        historyList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            val recent = conversations.messages(tab.id, persistentHistory).takeLast(6)
            if (recent.isEmpty()) addView(label("No messages in this chat yet.", 12f, colors()[4]))
            else recent.forEach { addView(label("${if (it.role == "user") "You" else selectedProvider.label}: ${it.content.take(100)}", 12f, colors()[3]).apply { setPadding(dp(5), dp(5), dp(5), dp(5)) }) }
        }
        settingsPanel.addView(historyList!!)
        addDivider(settingsPanel)
        settingsPanel.addView(label("AVAILABLE FEATURES", 11f, colors()[4], true))
        settingsPanel.addView(label("AI chat, page summaries, browser tasks, image/PDF input, voice transcription and live model discovery are available. Saved memory is encrypted and opt-in.", 12f, colors()[4]))
        settingsPanel.addView(chip("Discover provider models") { discoverProviderModels() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)))
        addDivider(settingsPanel)
        settingsPanel.addView(label("PERSISTENT AI MEMORY", 11f, colors()[4], true))
        addSettingRow("Enable saved memory", "Only notes you explicitly save are retained. Used in Normal, non-temporary chats only.", memoryRepository.isEnabled()) { memoryRepository.setEnabled(it) }
        settingsPanel.addView(chip("Edit saved memory") {
            val editor = EditText(this).apply { minLines = 3; maxLines = 7; hint = "Write a note Nova may remember"; setText(memoryRepository.savedMemory().orEmpty()) }
            AlertDialog.Builder(this).setTitle("Saved AI memory").setMessage("Encrypted on this device. Never inferred automatically from chat history.").setView(editor)
                .setPositiveButton("Save") { _, _ -> runCatching { memoryRepository.saveUserAuthoredMemory(editor.text.toString()) }.onFailure { Toast.makeText(this, it.message ?: "Could not save", Toast.LENGTH_LONG).show() } }
                .setNegativeButton("Cancel", null).show()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)))
        settingsPanel.addView(chip("Delete saved memory") {
            AlertDialog.Builder(this).setMessage("Delete the encrypted saved note from this device?").setPositiveButton("Delete") { _, _ -> memoryRepository.clear() }.setNegativeButton("Cancel", null).show()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)))
        addDivider(settingsPanel)
        settingsPanel.addView(label("PREFERENCES", 11f, colors()[4], true))
        addSettingRow("Temporary chat", "Not saved to chat history", incognito) { value ->
            incognito = value
            updatePersistentMode()
            dialog.dismiss()
            showAiAssistantWithTemporaryMode(tab.id, incognito)
        }
        addDivider(settingsPanel)
        settingsPanel.addView(label("APPEARANCE", 11f, colors()[4], true))
        settingsPanel.addView(chip(if (darkMode) "Dark mode  ✓     Switch to light" else "Light mode  ✓     Switch to dark") {
            settings.update { it.copy(darkMode = !darkMode) }
            dialog.dismiss()
            showAiAssistantWithTemporaryMode(tab.id, incognito)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)).apply { topMargin = dp(8) })

        settingsScroll.addView(settingsPanel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        bodyFrame.addView(mainPanel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        bodyFrame.addView(settingsScroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.background = android.graphics.drawable.ColorDrawable(colors()[0])
        mainPanel.background = android.graphics.drawable.ColorDrawable(colors()[0])
        settingsPanel.background = android.graphics.drawable.ColorDrawable(colors()[0])
        root.addView(header)
        root.addView(bodyFrame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        composer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(4))
        }
        val composerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = rounded(colors()[1], 20, colors()[5])
        }
        messageInput.setTextColor(colors()[3])
        messageInput.setHintTextColor(colors()[4])
        messageInput.background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        if (android.os.Build.VERSION.SDK_INT >= 29) messageInput.textCursorDrawable?.setTint(colors()[6])
        composerCard.addView(messageInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val composerControls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        lateinit var plusButton: TextView
        plusButton = chip("＋") {
            AlertDialog.Builder(this).setTitle("Add to Nova AI").setItems(arrayOf("Attach image or PDF", "Capture page screenshot", "Voice input", "Manage API keys")) { _, choice ->
                when (choice) {
                    0 -> {
                        pendingAiAttachmentRequestSessionId = activeAiAttachmentSessionId
                        aiAttachmentPicker.launch(arrayOf("image/*", "application/pdf"))
                    }
                    1 -> runCatching {
                        val view = browser.view; require(view.width > 0 && view.height > 0)
                        val factor = minOf(1f, 1400f / maxOf(view.width, view.height).toFloat())
                        val bitmap = Bitmap.createBitmap((view.width * factor).toInt().coerceAtLeast(1), (view.height * factor).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                        Canvas(bitmap).apply { scale(factor, factor); view.draw(this) }; encodeAiBitmap(bitmap, "Current page screenshot")
                    }.onSuccess { item ->
                        val used = pendingAiAttachments.sumOf { it.base64Data.length }
                        if (pendingAiAttachments.size < 8 && used + item.base64Data.length <= 12 * 1024 * 1024) {
                            pendingAiAttachments += item
                        } else {
                            Toast.makeText(this, "The attachment limit is 8 files and 12 MB total.", Toast.LENGTH_LONG).show()
                        }
                        activeAiAttachmentStatus?.text = if (pendingAiAttachments.isEmpty()) "No attachments" else "${pendingAiAttachments.size} attachment(s) ready"
                    }.onFailure { Toast.makeText(this, it.message ?: "Screenshot failed", Toast.LENGTH_LONG).show() }
                    2 -> runCatching { aiVoiceLauncher.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM); putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to Nova")
                    }) }.onFailure { Toast.makeText(this, "Speech input is unavailable", Toast.LENGTH_LONG).show() }
                    3 -> showAiKeyManager()
                }
            }.show()
        }
        composerControls.addView(plusButton, LinearLayout.LayoutParams(dp(38), dp(38)))
        modelButton = chip(if (autoModel) "Auto" else selectedProvider.label) { showProviderPicker() }
        composerControls.addView(modelButton!!, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)).apply { leftMargin = dp(6) })
        composerControls.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val attachmentStatus = label("No attachments", 10f, colors()[4])
        pendingAiAttachments.clear()
        activeAiAttachmentSessionId = "${tab.id}:${System.nanoTime()}"
        pendingAiAttachmentRequestSessionId = null
        activeAiComposerInput = messageInput; activeAiAttachmentStatus = attachmentStatus
        fun submitComposer() {
            val attachments = pendingAiAttachments.toList()
            val wasBusy = AiConversationGenerationRegistry.inFlightTabs.contains(tab.id)
            runPrompt(messageInput.text.toString(), attachments = attachments)
            if (!wasBusy && AiConversationGenerationRegistry.inFlightTabs.contains(tab.id)) { pendingAiAttachments.clear(); attachmentStatus.text = "No attachments" }
        }
        val sendButton = TextView(this).apply {
            text = "↑"
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = rounded(Color.rgb(109, 75, 195), 24)
            setOnClickListener { submitComposer() }
        }
        composerControls.addView(sendButton, LinearLayout.LayoutParams(dp(42), dp(42)))
        composerCard.addView(composerControls)
        composer.addView(composerCard)
        composer.addView(attachmentStatus)
        composer.addView(label("Attachments apply to one message only; reattach them for follow-ups. AI can make mistakes.", 10f, colors()[4]).apply { gravity = Gravity.CENTER; setPadding(0, dp(5), 0, 0) })
        root.addView(composer)

        var lastCatalogProvider = selectedProvider
        providerSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val provider = providers.getOrElse(position) { AiProvider.PERPLEXITY }
                modelInput.setText(providerSettings.model(provider))
                if (provider != lastCatalogProvider) { lastCatalogProvider = provider; credentials.getKey(provider)?.let { it.fill('\u0000'); discoverProviderModels() } }
            }
        }
        messageInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) { submitComposer(); true } else false
        }
        cancelButton.setOnClickListener {
            if (activeAgentRuntime != null) {
                cancelActiveBrowserAgent()
            } else {
                activeAiRequests[tab.id]?.cancel()
                AiConversationGenerationRegistry.invalidate(tab.id)
            }
            Toast.makeText(this, "Cancelling the AI request…", Toast.LENGTH_SHORT).show()
        }
        val summaryRoute = BrowserNetworkRoutingPolicy.select(tab.mode, settings.read().oneVpnEnabled, if (tab.engineOverride) tab.engine else null).route
        val summaryAction = quickActions.getChildAt(0) as? Button
        summaryAction?.setOnClickListener {
            if (tab.mode == TabMode.GUEST || summaryRoute != BrowserNetworkRoute.DIRECT) {
                Toast.makeText(this, "Page summaries are disabled on Guest/Tor and 1VPN routes to avoid sending page content outside the selected route.", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            if (!AiConversationGenerationRegistry.inFlightTabs.add(tab.id)) {
                Toast.makeText(this, "Wait for the current Nova AI request to finish", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val currentTab = tabManager.find(tab.id)
            val summaryEngine = engines[tab.id]
            if (currentTab == null || summaryEngine == null || tabManager.activeTabId != tab.id || browser !== summaryEngine) {
                AiConversationGenerationRegistry.inFlightTabs.remove(tab.id)
                Toast.makeText(this, "The active tab changed. Reopen Nova AI and try again.", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            val request = PageSummaryRequest(tab.id, summaryEngine, currentTab.url)
            pendingPageSummaryRequest = request
            val expectedGeneration = aiGeneration(tab.id)
            status.text = "Nova · Reading page for AI summary…"
            runCatching {
                summaryEngine.extractPageText { pageText ->
                    runOnUiThread {
                        val latest = tabManager.find(request.tabId)
                        val stillCurrent = pendingPageSummaryRequest === request && tabManager.activeTabId == request.tabId && browser === request.engine && engines[request.tabId] === request.engine && latest?.url == request.url
                        if (!stillCurrent) {
                            AiConversationGenerationRegistry.inFlightTabs.remove(tab.id)
                            if (pendingPageSummaryRequest === request) pendingPageSummaryRequest = null
                            Toast.makeText(this, "The page changed while it was being read. No page text was sent.", Toast.LENGTH_LONG).show()
                        } else if (pageText.isNullOrBlank()) {
                            AiConversationGenerationRegistry.inFlightTabs.remove(tab.id)
                            pendingPageSummaryRequest = null
                            status.text = "Nova · Page text unavailable"
                            Toast.makeText(this, "Could not read page text from this engine or page", Toast.LENGTH_LONG).show()
                        } else runPrompt("Summarize the current page in clear bullet points. Include the main idea, important details and any caveats.", pageText, expectedGeneration, alreadyReserved = true, pageRequest = request)
                    }
                }
            }.onFailure { error ->
                AiConversationGenerationRegistry.inFlightTabs.remove(tab.id)
                if (pendingPageSummaryRequest === request) pendingPageSummaryRequest = null
                Toast.makeText(this, error.message ?: "Could not read the page", Toast.LENGTH_LONG).show()
            }
        }
        summaryAction?.isEnabled = tab.mode != TabMode.GUEST && summaryRoute == BrowserNetworkRoute.DIRECT
        cancelButton.setTextColor(colors()[3])
        cancelButton.background = rounded(colors()[2], 12)
        cancelButton.setOnClickListener {
            if (activeAgentRuntime != null) {
                cancelActiveBrowserAgent()
            } else {
                activeAiRequests[tab.id]?.cancel()
                AiConversationGenerationRegistry.invalidate(tab.id)
            }
            Toast.makeText(this, "Cancelling the AI request…", Toast.LENGTH_SHORT).show()
        }
        mainPanel.addView(cancelButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)).apply { topMargin = dp(6) })
        cancelButton.visibility = View.GONE
        renderConversation()
        dialog.setContentView(root)
        dialog.setOnDismissListener {
            cancelActiveBrowserAgent()
            if (activeAiRequests[tab.id] != null) AiConversationGenerationRegistry.invalidate(tab.id)
            activeAiRequests[tab.id]?.cancel()
            if (pendingPageSummaryRequest?.tabId == tab.id) pendingPageSummaryRequest = null
            activeAiAttachmentSessionId = null
            pendingAiAttachmentRequestSessionId = null
            pendingAiAttachments.clear(); activeAiComposerInput = null; activeAiAttachmentStatus = null
        }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(colors()[0]))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            statusBarColor = colors()[0]
            navigationBarColor = colors()[0]
            decorView.systemUiVisibility = if (darkMode) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
    }

    private fun showAiAssistantWithTemporaryMode(tabId: String, temporary: Boolean) {
        if (temporary) aiTemporaryChatTabs.add(tabId) else {
            aiTemporaryChatTabs.remove(tabId)
            aiConversations.clear(tabId, false)
        }
        if (tabManager.activeTabId == tabId) showAiAssistant()
    }

    private fun saveCurrentPageOffline() {
        val engine = browser as? CefriumBrowserEngine ?: return
        val active = tabManager.active() ?: return
        if (active.mode != TabMode.NORMAL) {
            Toast.makeText(this, "Offline saves are available only in normal tabs", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this).setTitle("Save page offline?")
            .setMessage("Nova will reload this page and save the GET resources it observes to this device. Lazy-loaded content, login state and form submissions may not be included. Avoid saving sensitive account pages.")
            .setPositiveButton("Save offline") { _, _ ->
                engine.saveCurrentPageOffline(active.title.ifBlank { currentUrl })
                Toast.makeText(this, "Reloading this page to capture its resources…", Toast.LENGTH_SHORT).show()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showOfflinePages() {
        val engine = browser as? CefriumBrowserEngine ?: run {
            Toast.makeText(this, "Offline pages are available only in Cefrium tabs.", Toast.LENGTH_LONG).show()
            return
        }
        val records = engine.offlinePageList()
        if (records.isEmpty()) {
            AlertDialog.Builder(this).setTitle("Offline pages")
                .setMessage("No offline pages have been saved on this device yet. Save a page from a Cefrium Normal tab to read it without a connection. Offline copies stay on this device and are not included in cloud sync.")
                .setPositiveButton("Save current page") { _, _ -> saveCurrentPageOffline() }
                .setNegativeButton("Done", null).show()
            return
        }
        val list = ListView(this)
        val labels = records.map { record ->
            val completeness = if (record.hasNoKnownGaps) "No detected capture gaps" else "Partial capture"
            "${record.title}\n$completeness · ${record.resourceCount} resources · ${formatBytes(record.byteCount)}\n${record.originalUrl}"
        }
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
        list.adapter = adapter
        val dialog = AlertDialog.Builder(this).setTitle("Offline pages · tap to open · hold to delete").setView(list)
            .setPositiveButton("Done", null).create()
        list.setOnItemClickListener { _, _, position, _ ->
            val selected = records[position]
            if (engine.openOfflineSnapshot(selected.id)) {
                currentUrl = selected.originalUrl
                updateAddressBarVisibility(false)
                address.setText(selected.originalUrl)
                status.text = "Nova · Normal · Offline copy"
                persistTabs()
                dialog.dismiss()
            } else Toast.makeText(this, "This archive failed its integrity check", Toast.LENGTH_LONG).show()
        }
        list.setOnItemLongClickListener { _, _, position, _ ->
            val selected = records[position]
            AlertDialog.Builder(this).setTitle("Delete offline page?")
                .setMessage("Delete the saved copy of ${selected.title} from this device?")
                .setPositiveButton("Delete") { _, _ ->
                    if (!engine.removeOfflinePage(selected.id)) {
                        Toast.makeText(this, "Exit the active offline copy before deleting it", Toast.LENGTH_LONG).show()
                    } else {
                        dialog.dismiss()
                        showOfflinePages()
                    }
                }.setNegativeButton("Cancel", null).show()
            true
        }
        dialog.show()
    }

    private fun showPageDataUsage() {
        val engine = browser as? CefriumBrowserEngine ?: return
        val (bytes, blocked) = engine.pageDataUsage()
        AlertDialog.Builder(this).setTitle("Page data usage")
            .setMessage("Bytes received from the network for this page: ${formatBytes(bytes)}\nData Saver-blocked requests: $blocked\n\nThe byte count comes from Cefrium's completed-resource network callbacks. Blocked request counts are not converted into estimated bytes saved. Data Saver currently blocks images, media and prefetches on Cefrium normal tabs.")
            .setPositiveButton("Done", null).show()
    }

    private fun isSameActiveNavigation(tabId: String, engine: BrowserEngine, url: String): Boolean {
        val current = tabManager.find(tabId) ?: return false
        return tabManager.activeTabId == tabId && engines[tabId] === engine &&
            ::browser.isInitialized && browser === engine && current.url == url && currentUrl == url
    }

    private fun handoffCurrentPageToGecko(
        expectedTabId: String? = null,
        expectedEngine: BrowserEngine? = null,
        expectedUrl: String? = null
    ) {
        if (settings.read().oneVpnEnabled) {
            Toast.makeText(this, "Gecko is direct-only. Turn off 1VPN before switching engines.", Toast.LENGTH_LONG).show()
            return
        }
        val active = tabManager.active() ?: return
        val source = engines[active.id] ?: return
        val url = expectedUrl ?: currentUrl
        fun handoffIsStillEligible(): Boolean =
            (expectedTabId == null || active.id == expectedTabId) &&
                (expectedEngine == null || source === expectedEngine) &&
                active.mode == TabMode.NORMAL && source === browser &&
                source is CefriumBrowserEngine && !source.isOfflineMode() &&
                source.canSafelyHandoffCurrentPage() && currentUrl == url &&
                tabManager.find(active.id)?.url == url &&
                NavigationHistoryPolicy.normalizeUrl(url) != null &&
                (expectedUrl == null || isSameActiveNavigation(active.id, source, expectedUrl))
        if (!handoffIsStillEligible()) {
            Toast.makeText(this, "The page changed or cannot be safely handed off. No engine switch was started.", Toast.LENGTH_LONG).show()
            return
        }
        if (splitSecondaryTabId != null) {
            if (!exitSplitView(releaseSecondaryEngine = true)) return
            Toast.makeText(this, "Split view was closed before switching engines to stay within Nova's memory budget.", Toast.LENGTH_SHORT).show()
        }
        if (!handoffIsStillEligible() || engines[active.id] !== source || !::browser.isInitialized || browser !== source) {
            Toast.makeText(this, "The page changed while Split View was closing. No engine switch was started.", Toast.LENGTH_SHORT).show()
            return
        }
        if (liveEngineLimit() < 2) {
            Toast.makeText(this, "Engine handoff is unavailable under the current memory budget.", Toast.LENGTH_LONG).show()
            return
        }
        while (engines.size >= liveEngineLimit()) {
            val candidate = engines.entries.firstOrNull { (candidateId, _) ->
                candidateId != active.id &&
                    BrowserEngineEvictionPolicy.canEvict(tabManager.find(candidateId)?.mode, isActive = false)
            }
            if (candidate == null) {
                Toast.makeText(this, "Nova could not safely free an engine slot. Engine handoff was cancelled.", Toast.LENGTH_LONG).show()
                return
            }
            val closed = runCatching {
                candidate.value.setActive(false)
                candidate.value.close()
            }.isSuccess
            if (!closed) {
                Toast.makeText(this, "A background engine could not be closed safely. Engine handoff was cancelled.", Toast.LENGTH_LONG).show()
                return
            }
            engines.remove(candidate.key, candidate.value)
        }
        if (!handoffIsStillEligible() || engines[active.id] !== source || browser !== source) {
            Toast.makeText(this, "The page changed while freeing memory. No engine switch was started.", Toast.LENGTH_SHORT).show()
            return
        }

        val replacementTab = active.copy(
            url = url, engine = EngineType.GECKO, engineOverride = true, isLoading = true, progress = 0
        )
        val replacement = runCatching { createEngine(replacementTab, load = false) }
            .getOrElse {
                Toast.makeText(this, "Gecko could not be started. The original page engine was kept.", Toast.LENGTH_LONG).show()
                return
            }

        try {
            source.setActive(false)
            engines[active.id] = replacement
            tabManager.update(active.id) {
                it.copy(url = url, engine = EngineType.GECKO, engineOverride = true, isLoading = true, progress = 0)
            }
            persistTabs()
            check(selectTab(active.id)) { "Gecko could not become the active tab" }
            replacement.loadUrl(url)
            check(runCatching { source.close() }.isSuccess) { "The previous engine could not close safely." }
            Toast.makeText(this, "Opened in Gecko. No POST data or form state was transferred.", Toast.LENGTH_LONG).show()
        } catch (failure: Exception) {
            engines[active.id] = source
            tabManager.update(active.id) { active }
            runCatching { persistTabs() }
            runCatching { replacement.close() }
            val originalRestored = runCatching { selectTab(active.id) }.getOrDefault(false)
            Toast.makeText(this, if (originalRestored) "Gecko handoff failed. The original engine was restored." else "Gecko handoff failed and the original engine could not be reattached. Retry opening the tab.", Toast.LENGTH_LONG).show()
        }
    }

    private fun saveCefriumDownload(sourceUrl: String, title: String, sourcePath: String) {
        downloadExecutor.execute {
            val source = File(sourcePath)
            if (!source.isFile) {
                runOnUiThread { Toast.makeText(this, "Cefrium download file was not found", Toast.LENGTH_LONG).show() }
                return@execute
            }
            val fileName = title.ifBlank { source.name }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                .take(120).ifBlank { "nova-download" }
            val mime = java.net.URLConnection.guessContentTypeFromName(fileName) ?: "application/octet-stream"
            var destination: Uri? = null
            try {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Nova")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                destination = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("Unable to create Downloads entry")
                val output = contentResolver.openOutputStream(destination!!) ?: error("Unable to open Downloads entry")
                source.inputStream().use { input -> output.use { input.copyTo(it) } }
                contentResolver.update(destination!!, ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }, null, null)
                downloads.recordCompleted(sourceUrl, fileName, destination.toString())
                source.delete()
                runOnUiThread { Toast.makeText(this, "Saved to Downloads/Nova", Toast.LENGTH_LONG).show() }
            } catch (error: Exception) {
                destination?.let { runCatching { contentResolver.delete(it, null, null) } }
                runOnUiThread {
                    Toast.makeText(this, "Downloaded, but could not publish to Downloads: " + (error.message ?: "storage error"), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun navigateInput(input: String) {
        val raw = input.trim(); if (raw.isEmpty()) return
        val resolved = runCatching { com.nova.browser.engine.NovaCore.resolveNavigation(raw) }.getOrNull()
        if (resolved == null) { Toast.makeText(this, "This address is not supported", Toast.LENGTH_SHORT).show(); return }
        val target = if (resolved.startsWith("SEARCH:")) settings.read().searchProvider.template + URLEncoder.encode(resolved.removePrefix("SEARCH:"), "UTF-8") else resolved
        navigate(target)
    }

    private fun navigate(url: String) {
        if (!::browser.isInitialized) return
        val active = tabManager.active() ?: return
        val requested = if (url == "about:home") settings.read().homePage else url
        val isNovaHome = requested == NOVA_HOME_URL
        val homeSettings = settings.read()
        val engineUrl = if (isNovaHome) NovaHomePage.dataUri(homeSettings.searchProvider, homeSettings.homePageTheme, NovaHomePage.bestScore(this), NovaHomePage.isOffline(this)) else requested
        val storedUrl = if (isNovaHome) NOVA_HOME_URL else requested
        currentUrl = storedUrl
        updateAddressBarVisibility(isNovaHome)
        address.setText(if (isNovaHome) "" else requested)
        val load = runCatching { browser.loadUrl(engineUrl) }
        if (load.isFailure) { status.text = "Page could not be opened"; Toast.makeText(this, "Could not open this page", Toast.LENGTH_SHORT).show(); return }
        tabManager.update(active.id) { it.copy(url = storedUrl, title = if (isNovaHome) "Nova" else requested, isLoading = true, progress = 0) }
        persistTabs(); status.text = "Nova · ${if (isNovaHome) "Home" else "Loading"} · ${engineLabel(browser.type)}"
    }

    private fun updateAddressBarVisibility(isHome: Boolean) {
        if (::addressBar.isInitialized) addressBar.visibility = if (isHome) View.GONE else View.VISIBLE
    }

    private fun completeFilePrompt(uris: List<Uri>) {
        val pending = pendingFilePrompt ?: return
        pendingFilePrompt = null
        val ownerStillExists = tabManager.find(pending.tabId) != null && engines[pending.tabId] === pending.engine
        val response = if (!ownerStillExists || uris.isEmpty()) {
            pending.prompt.dismiss()
        } else if (pending.prompt.type == FilePrompt.Type.SINGLE) {
            pending.prompt.confirm(this, uris.first())
        } else {
            pending.prompt.confirm(this, uris.toTypedArray())
        }
        pending.result.complete(response)
    }
    private fun completeFolderPrompt(uri: Uri?) {
        val pending = pendingFilePrompt ?: return
        pendingFilePrompt = null
        val ownerStillExists = tabManager.find(pending.tabId) != null && engines[pending.tabId] === pending.engine
        pending.result.complete(if (!ownerStillExists || uri == null) pending.prompt.dismiss() else pending.prompt.confirm(this, uri))
    }

    private fun saveExternalResponse(response: WebResponse) {
        val body = response.body ?: run { downloads.enqueue(response.uri, response.uri.substringAfterLast('/')); return }
        val sourceUrl = response.uri; val headers = response.headers
        val disposition = headers.entries.firstOrNull { it.key.equals("Content-Disposition", true) }?.value.orEmpty()
        val suggested = disposition.substringAfter("filename=", "").substringBefore(';').trim().trim('"')
            .ifBlank { sourceUrl.substringAfterLast('/').substringBefore('?').ifBlank { "nova-download" } }
        val fileName = suggested.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(120).ifBlank { "nova-download" }
        val mime = headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value?.substringBefore(';')?.trim()?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        downloadExecutor.execute {
            var destination: Uri? = null
            try {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName); put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Nova")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                destination = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("Unable to create Downloads entry")
                val output = contentResolver.openOutputStream(destination!!) ?: error("Unable to open Downloads entry")
                body.use { input -> output.use { input.copyTo(it) } }
                contentResolver.update(destination!!, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                downloads.recordCompleted(sourceUrl, fileName, destination.toString())
                runOnUiThread { Toast.makeText(this, "Saved to Downloads/Nova", Toast.LENGTH_LONG).show() }
            } catch (error: Exception) {
                runCatching { body.close() }; destination?.let { runCatching { contentResolver.delete(it, null, null) } }
                runOnUiThread { Toast.makeText(this, "Download failed: ${error.message ?: "storage error"}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun updateAddressSuggestions(query: String) {
        if (!::history.isInitialized || !::bookmarks.isInitialized) return
        currentAddressSuggestions = com.nova.browser.NavigationSuggestions.suggest(
            query, history.recent(80).map { it.url } + bookmarks.all().map { it.url }, 8)
        suggestionsAdapter.clear(); suggestionsAdapter.addAll(currentAddressSuggestions); suggestionsAdapter.notifyDataSetChanged()
        if (currentAddressSuggestions.isNotEmpty() && address.hasFocus()) address.showDropDown() else address.dismissDropDown()
    }

    private fun showTabs() {
        val light = settings.read().homePageTheme.name == "LIGHT"
        val page = if (light) Color.rgb(245, 244, 248) else Color.rgb(23, 21, 29)
        val surface = if (light) Color.WHITE else Color.rgb(36, 33, 44)
        val foreground = if (light) Color.rgb(64, 56, 74) else Color.rgb(231, 225, 239)
        val muted = if (light) Color.rgb(130, 123, 137) else Color.rgb(184, 177, 194)
        val accent = Color.rgb(155, 134, 200)
        val border = if (light) Color.rgb(234, 230, 239) else Color.rgb(56, 51, 66)
        val dialog = android.app.Dialog(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
            setBackgroundColor(page)
        }
        fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
            this.text = text; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        fun control(text: String, description: String, onClick: () -> Unit) = TextView(this).apply {
            this.text = text; contentDescription = description; textSize = 23f
            gravity = Gravity.CENTER; setTextColor(accent)
            setPadding(dp(8), 0, dp(8), 0); minWidth = dp(40); minHeight = dp(42)
            setOnClickListener { onClick() }
        }
        var selectedMode = TabMode.NORMAL
        var gridMode = true
        var searchVisible = false
        val search = EditText(this).apply {
            hint = "Search tabs by title or address"; setSingleLine(true)
            textSize = 14f; setTextColor(foreground); setHintTextColor(muted)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(surface); cornerRadius = dp(15).toFloat(); setStroke(dp(1), border)
            }
            visibility = View.GONE
        }
        val title = label("Your tabs", 23f, foreground, true)
        val subtitle = label("", 12f, muted)
        val headerText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(title); addView(subtitle) }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(headerText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(14), 0, dp(24)) }
        scroll.addView(content)
        val tabsBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = android.graphics.drawable.GradientDrawable().apply { setColor(surface); cornerRadius = dp(24).toFloat() }
        }
        val chipViews = linkedMapOf<TabMode, TextView>()
        var refreshTabs: () -> Unit = {}
        val searchRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val sectionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val sectionTitle = label("Normal browsing", 13f, muted, true)
        sectionRow.addView(sectionTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val layoutToggle = control("▦", "Switch grid or list layout") { gridMode = !gridMode; refreshTabs() }
        sectionRow.addView(layoutToggle)
        fun rounded(color: Int, stroke: Int = color, radius: Int = 16) = android.graphics.drawable.GradientDrawable().apply {
            setColor(color); cornerRadius = dp(radius).toFloat(); setStroke(dp(1), stroke)
        }
        fun addTabCard(parent: LinearLayout, tab: BrowserTab, compact: Boolean) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(9), dp(9), dp(9), dp(9))
                background = rounded(surface, if (tab.id == tabManager.activeTabId) accent else border, 17)
                isClickable = true; isFocusable = true
                setOnClickListener { dialog.dismiss(); selectTab(tab.id) }
                setOnLongClickListener { showTabActions(tab); true }
            }
            if (!compact) {
                val preview = FrameLayout(this).apply {
                    background = rounded(if (light) Color.rgb(247, 245, 250) else Color.rgb(29, 26, 36), border, 11)
                }
                val host = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(9), dp(10), dp(8)) }
                val previewTop = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                val dot = TextView(this).apply {
                    text = tab.title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "N"
                    textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                    background = rounded(accent, accent, 8)
                    layoutParams = LinearLayout.LayoutParams(dp(27), dp(27))
                }
                previewTop.addView(dot)
                previewTop.addView(label("  NOVA", 10f, muted, true))
                host.addView(previewTop)
                val previewTitle = label(tab.title.take(48), 13f, foreground, true)
                previewTitle.maxLines = 2
                val previewUrl = label(tab.url.removePrefix("https://").removePrefix("http://").take(48), 10f, muted)
                val spacer = View(this); host.addView(spacer, LinearLayout.LayoutParams(1, dp(9)))
                host.addView(previewTitle); host.addView(previewUrl)
                preview.addView(host, FrameLayout.LayoutParams(-1, -1))
                val close = TextView(this).apply {
                    text = "×"; textSize = 19f; gravity = Gravity.CENTER; setTextColor(muted)
                    background = rounded(surface, border, 20)
                    layoutParams = FrameLayout.LayoutParams(dp(28), dp(28), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(5), dp(5), 0) }
                    setOnClickListener { closeTab(tab.id); refreshTabs() }
                    contentDescription = "Close ${tab.title}"
                }
                preview.addView(close)
                card.addView(preview, LinearLayout.LayoutParams(-1, dp(112)))
            }
            val info = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, 0) }
            val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val name = label(tab.title.ifBlank { "New tab" }, 13f, foreground, true); name.maxLines = 1; name.ellipsize = android.text.TextUtils.TruncateAt.END
            val addressText = label(tab.url.removePrefix("https://").removePrefix("http://").take(42), 10f, muted); addressText.maxLines = 1; addressText.ellipsize = android.text.TextUtils.TruncateAt.END
            details.addView(name); details.addView(addressText)
            info.addView(details, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (tab.id == tabManager.activeTabId) info.addView(label("ACTIVE", 8f, accent, true))
            card.addView(info)
            parent.addView(card)
        }
        refreshTabs = refreshTabs@{
            val count = tabManager.all().count { it.mode == selectedMode }
            val modeName = when (selectedMode) { TabMode.NORMAL -> "Normal"; TabMode.PRIVATE -> "Private"; TabMode.GUEST -> "Guest" }
            title.text = "Your tabs"
            subtitle.text = "$count ${if (count == 1) "tab" else "tabs"} · $modeName"
            sectionTitle.text = when (selectedMode) {
                TabMode.NORMAL -> "Normal browsing"
                TabMode.PRIVATE -> "Private browsing"
                TabMode.GUEST -> "Guest browsing · Tor protected"
            }
            chipViews.forEach { (mode, chip) ->
                val active = mode == selectedMode
                chip.setTextColor(if (active) Color.WHITE else accent)
                chip.background = rounded(if (active) accent else Color.TRANSPARENT, if (active) accent else Color.TRANSPARENT, 22)
                chip.alpha = if (active) 1f else .92f
            }
            content.removeAllViews()
            if (selectedMode != TabMode.NORMAL) {
                val note = when (selectedMode) {
                    TabMode.PRIVATE -> "Private browsing opens in its own GeckoView session. It does not use Tor, and its pages are not mixed with Normal tabs. Tap + to start a Private session."
                    TabMode.GUEST -> "Guest browsing uses an isolated GeckoView session through Tor. If Tor is unavailable, Nova will not connect directly. Tap + to start a Guest session."
                    else -> ""
                }
                val empty = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                    setPadding(dp(24), dp(44), dp(24), dp(44)); background = rounded(surface, border, 20)
                }
                empty.addView(label(if (selectedMode == TabMode.PRIVATE) "Private session" else "Guest session", 18f, foreground, true))
                val message = label(note, 13f, muted); message.gravity = Gravity.CENTER; message.setPadding(0, dp(10), 0, 0)
                empty.addView(message)
                content.addView(empty, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
                return@refreshTabs
            }
            val query = search.text.toString().trim().lowercase()
            val rows = tabManager.all().filter { tab -> tab.mode == TabMode.NORMAL &&
                (query.isBlank() || tab.title.lowercase().contains(query) || tab.url.lowercase().contains(query))
            }.sortedByDescending { it.lastAccessedAt }
            if (rows.isEmpty()) {
                val empty = label(if (query.isBlank()) "No normal tabs yet. Tap + to open one." else "No tabs match your search.", 14f, muted)
                empty.gravity = Gravity.CENTER; empty.setPadding(dp(20), dp(54), dp(20), dp(54))
                content.addView(empty)
                return@refreshTabs
            }
            if (gridMode) {
                rows.chunked(2).forEach { pair ->
                    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP }
                    pair.forEach { tab ->
                        val holder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                        addTabCard(holder, tab, false)
                        row.addView(holder, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (pair.indexOf(tab) == 0) rightMargin = dp(6) else leftMargin = dp(6)
                            bottomMargin = dp(12)
                        })
                    }
                    if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                    content.addView(row)
                }
            } else {
                rows.forEach { tab ->
                    val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(12), dp(12), dp(12)); background = rounded(surface, border, 14); isClickable = true; setOnClickListener { dialog.dismiss(); selectTab(tab.id) } }
                    val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                    info.addView(label(tab.title, 14f, foreground, true)); info.addView(label(tab.url.take(80), 11f, muted))
                    line.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    val close = control("×", "Close ${tab.title}") { closeTab(tab.id); refreshTabs() }
                    line.addView(close); row.addView(line)
                    row.setOnLongClickListener { showTabActions(tab); true }
                    content.addView(row, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(9) })
                }
            }
        }
        listOf(TabMode.NORMAL, TabMode.PRIVATE, TabMode.GUEST).forEach { mode ->
            val chip = TextView(this).apply {
                text = when (mode) { TabMode.NORMAL -> "Normal"; TabMode.PRIVATE -> "Private"; TabMode.GUEST -> "Guest" }
                textSize = 12f; gravity = Gravity.CENTER; setPadding(dp(13), dp(10), dp(13), dp(10)); isClickable = true
                setOnClickListener { selectedMode = mode; refreshTabs() }
            }
            chipViews[mode] = chip
            tabsBar.addView(chip, LinearLayout.LayoutParams(0, dp(40), 1f))
        }
        header.addView(control("+", "Add tab") {
            dialog.dismiss()
            createTab(selectedMode, settings.read().homePage)
        })
        header.addView(control("⌕", "Search tabs") {
            searchVisible = !searchVisible; search.visibility = if (searchVisible) View.VISIBLE else View.GONE
            if (searchVisible) { search.requestFocus(); val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager; imm.showSoftInput(search, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT) }
        })
        val more = control("⋮", "More tab options") { }
        more.setOnClickListener {
            PopupMenu(this, more).apply {
                menu.add(if (gridMode) "Switch to list view" else "Switch to grid view").setOnMenuItemClickListener { gridMode = !gridMode; refreshTabs(); true }
                menu.add("Close tab switcher").setOnMenuItemClickListener { dialog.dismiss(); true }
                show()
            }
        }
        header.addView(more)
        searchRow.addView(search)
        search.addTextChangedListener(simpleWatcher { refreshTabs() })
        root.addView(header)
        root.addView(tabsBar, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(17) })
        root.addView(searchRow, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        root.addView(sectionRow, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(15); bottomMargin = dp(8) })
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        dialog.setContentView(root)
        dialog.setOnDismissListener { }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(page))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            statusBarColor = page; navigationBarColor = page
            decorView.systemUiVisibility = if (light) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
        }
        refreshTabs()
    }

    private fun showTabActions(tab: BrowserTab) {
        val actions = arrayOf("Switch to tab", "Rename tab", "Set group", "Move to workspace", "Close tab")
        AlertDialog.Builder(this).setTitle(tab.title).setItems(actions) { _, which -> when (which) {
            0 -> selectTab(tab.id)
            1 -> promptText("Rename tab", tab.title) { value -> tabManager.rename(tab.id, value); persistTabs() }
            2 -> promptText("Group name (blank removes group)", tab.groupName.orEmpty()) { value -> tabManager.setGroup(tab.id, value); persistTabs() }
            3 -> promptText("Workspace name", tab.workspace) { value ->
                if (tabManager.setWorkspace(tab.id, value) && tab.id == tabManager.activeTabId) activeWorkspace = value.trim().take(80)
                persistTabs()
            }
            4 -> closeTab(tab.id)
        } }.show()
    }
    private fun promptGroupCurrent() { tabManager.active()?.let { tab -> promptText("Group name (blank removes group)", tab.groupName.orEmpty()) { tabManager.setGroup(tab.id, it); persistTabs() } } }
    private fun promptWorkspaceCurrent() { tabManager.active()?.let { tab -> promptText("Workspace name", tab.workspace) { value ->
        if (tabManager.setWorkspace(tab.id, value)) activeWorkspace = value.trim().take(80)
        persistTabs()
    } } }
    private fun promptText(title: String, initial: String, onSave: (String) -> Unit) {
        val input = EditText(this).apply { setText(initial); setSelection(text.length); setPadding(dp(16), dp(10), dp(16), dp(10)) }
        AlertDialog.Builder(this).setTitle(title).setView(input).setPositiveButton("Save") { _, _ -> onSave(input.text.toString()) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun addCurrentBookmark() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val title = EditText(this).apply { hint = "Bookmark title"; setText(currentUrl) }
        val folder = EditText(this).apply { hint = "Folder"; setText("Bookmarks") }
        box.addView(title); box.addView(folder)
        AlertDialog.Builder(this).setTitle("Save bookmark").setView(box).setPositiveButton("Save") { _, _ ->
            val result = runCatching { bookmarks.add(currentUrl, title.text.toString(), folder.text.toString()) }
            val message = result.fold(
                onSuccess = { saved -> if (saved == null) "Only HTTP(S) pages can be bookmarked" else "Bookmark saved" },
                onFailure = { "Bookmark couldn't be saved. Please try again." }
            )
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }.setNegativeButton("Cancel", null).show()
    }

    private fun showBookmarks() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(4)) }
        val search = EditText(this).apply { hint = "Search bookmarks" }
        val folder = Spinner(this)
        val list = ListView(this)
        val folders = bookmarks.folders()
        folder.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, folders)
        box.addView(search); box.addView(folder); box.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(360)))
        var rows = emptyList<Bookmark>()
        fun refresh() {
            rows = bookmarks.search(search.text.toString(), folder.selectedItem?.toString())
            list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_2, android.R.id.text1,
                rows.map { "${it.title}\n${it.folder} · ${it.url}" })
        }
        search.addTextChangedListener(simpleWatcher { refresh() }); folder.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = refresh()
        }
        list.setOnItemClickListener { _, _, position, _ -> navigate(rows[position].url) }
        list.setOnItemLongClickListener { _, _, position, _ -> showBookmarkActions(rows[position]); true }
        AlertDialog.Builder(this).setTitle("Bookmarks").setView(box).setPositiveButton("Done", null)
            .setNeutralButton("Add current") { _, _ -> addCurrentBookmark() }.show()
        refresh()
    }

    private fun showBookmarkActions(bookmark: Bookmark) {
        val actions = arrayOf("Open", "Rename", "Move to folder", "Delete")
        AlertDialog.Builder(this).setTitle(bookmark.title).setItems(actions) { _, which -> when (which) {
            0 -> navigate(bookmark.url)
            1 -> promptText("Bookmark title", bookmark.title) { title -> performBookmarkEdit { bookmarks.updateTitle(bookmark.id, title) } }
            2 -> promptText("Folder name", bookmark.folder) { folder -> performBookmarkEdit { bookmarks.moveToFolder(bookmark.id, folder) } }
            3 -> AlertDialog.Builder(this).setMessage("Delete this bookmark?").setPositiveButton("Delete") { _, _ ->
                performBookmarkEdit { bookmarks.remove(bookmark.id) }
            }
                .setNegativeButton("Cancel", null).show()
        } }.show()
    }

    private fun performBookmarkEdit(action: () -> Unit) {
        runCatching(action).onFailure {
            Toast.makeText(this, "Bookmark edit wasn't saved. Please try again.", Toast.LENGTH_LONG).show()
        }
    }

    private fun addCurrentToReadingList() {
        if (tabManager.active()?.mode != TabMode.NORMAL) {
            Toast.makeText(this, "Reading List saves pages only from Normal tabs", Toast.LENGTH_LONG).show()
            return
        }
        val title = tabManager.active()?.title?.takeIf { it.isNotBlank() } ?: currentUrl
        val message = runCatching { readingList.add(currentUrl, title) }.fold(
            onSuccess = { entry -> if (entry == null) "Only HTTP(S) pages can be saved" else "Saved to Reading List" },
            onFailure = { "Reading List couldn't be saved. Please try again." }
        )
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun showReadingList() {
        if (tabManager.active()?.mode != TabMode.NORMAL) {
            Toast.makeText(this, "Reading List is unavailable in Private and Guest tabs", Toast.LENGTH_LONG).show()
            return
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(4))
        }
        val search = EditText(this).apply { hint = "Search Reading List" }
        val unread = CheckBox(this).apply { text = "Unread only" }
        val list = ListView(this)
        val empty = TextView(this).apply {
            text = "No saved pages. Use the menu to save an HTTP(S) page for later."
            setPadding(dp(16), dp(20), dp(16), dp(20))
            gravity = Gravity.CENTER
        }
        box.addView(search)
        box.addView(unread)
        box.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(360)))
        box.addView(empty)
        list.emptyView = empty
        var rows = emptyList<ReadingListEntry>()
        fun refresh() {
            rows = readingList.search(search.text.toString(), unread.isChecked)
            list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_2, android.R.id.text1,
                rows.map { entry -> "${if (entry.isRead) "Read" else "Unread"} · ${entry.title}\n${entry.url}" })
        }
        search.addTextChangedListener(simpleWatcher { refresh() })
        unread.setOnCheckedChangeListener { _, _ -> refresh() }
        list.setOnItemClickListener { _, _, position, _ -> navigate(rows[position].url) }
        list.setOnItemLongClickListener { _, _, position, _ ->
            showReadingListActions(rows[position]) { refresh() }
            true
        }
        AlertDialog.Builder(this).setTitle("Reading List").setView(box)
            .setPositiveButton("Done", null)
            .setNeutralButton("Save current") { _, _ -> addCurrentToReadingList() }
            .show()
        refresh()
    }

    private fun showReadingListActions(entry: ReadingListEntry, onChanged: () -> Unit) {
        val toggleAction = if (entry.isRead) "Mark unread" else "Mark read"
        AlertDialog.Builder(this).setTitle(entry.title)
            .setItems(arrayOf("Open", toggleAction, "Remove from Reading List")) { _, which ->
                when (which) {
                    0 -> navigate(entry.url)
                    1 -> runCatching { readingList.setRead(entry.id, !entry.isRead) }
                        .onSuccess { onChanged() }
                        .onFailure { Toast.makeText(this, "Reading List couldn't be updated.", Toast.LENGTH_LONG).show() }
                    2 -> AlertDialog.Builder(this).setMessage("Remove this saved page?")
                        .setPositiveButton("Remove") { _, _ ->
                            runCatching { readingList.remove(entry.id) }
                                .onSuccess { onChanged() }
                                .onFailure { Toast.makeText(this, "Reading List couldn't be updated.", Toast.LENGTH_LONG).show() }
                        }.setNegativeButton("Cancel", null).show()
                }
            }.show()
    }

    private fun showHistory() {
        val dark = settings.read().darkMode
        val background = Color.parseColor(if (dark) "#17151D" else "#F5F4F8")
        val surface = Color.parseColor(if (dark) "#24212C" else "#FFFFFF")
        val foreground = Color.parseColor(if (dark) "#E7E1EF" else "#40384A")
        val muted = Color.parseColor(if (dark) "#B8B1C2" else "#827B89")
        val divider = Color.parseColor(if (dark) "#393442" else "#E9E5EE")
        val accent = Color.parseColor("#9B86C8")
        val selectedBackground = Color.parseColor(if (dark) "#342D40" else "#F0EBF8")
        val dialog = android.app.Dialog(this)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(background)
            setPadding(dp(15), dp(8), dp(15), dp(8))
        }
        fun label(textValue: String, size: Float, color: Int, bold: Boolean = false) =
            TextView(this).apply {
                text = textValue
                textSize = size
                setTextColor(color)
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER_VERTICAL
            }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, 0, dp(5))
        }
        val title = label("History", 21f, foreground, true)
        header.addView(title, LinearLayout.LayoutParams(0, dp(48), 1f))
        val trashButton = Button(this).apply {
            text = "🗑"
            textSize = 18f
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            setPadding(0, 0, 0, 0)
            this.background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            setTextColor(foreground)
        }
        val closeButton = Button(this).apply {
            text = "×"
            textSize = 26f
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            setPadding(0, 0, 0, 0)
            this.background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            setTextColor(foreground)
        }
        header.addView(trashButton, LinearLayout.LayoutParams(dp(42), dp(44)))
        header.addView(closeButton, LinearLayout.LayoutParams(dp(42), dp(44)))
        page.addView(header)

        val searchBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(10), 0)
            this.background = android.graphics.drawable.GradientDrawable().apply {
                setColor(surface)
                cornerRadius = dp(13).toFloat()
                setStroke(dp(1), divider)
            }
        }
        searchBox.addView(label("⌕", 21f, muted), LinearLayout.LayoutParams(dp(25), dp(42)))
        val search = EditText(this).apply {
            hint = "Search history"
            textSize = 14f
            setTextColor(foreground)
            setHintTextColor(muted)
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            this.background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            setPadding(dp(3), 0, 0, 0)
        }
        searchBox.addView(search, LinearLayout.LayoutParams(0, dp(42), 1f))
        page.addView(searchBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply {
            bottomMargin = dp(5)
        })

        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        val rowsColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(rowsColumn, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        page.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val selectedUrls = linkedSetOf<String>()
        var visibleRows = emptyList<com.nova.browser.engine.NavigationRecord>()
        val dateKey = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.getDefault())
        val timeFormat = java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault())
        val todayKey = dateKey.format(java.util.Date())
        val yesterdayKey = dateKey.format(java.util.Date(System.currentTimeMillis() - 24L * 60L * 60L * 1000L))

        fun refresh() {
            rowsColumn.removeAllViews()
            val query = search.text?.toString()?.trim().orEmpty()
            visibleRows = history.search(query, 500)
            title.text = if (selectedUrls.isEmpty()) "History" else "${selectedUrls.size} selected"
            if (visibleRows.isEmpty()) {
                rowsColumn.addView(label(if (query.isEmpty()) "No browsing history yet" else "No matching history", 13f, muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(42), 0, dp(42))
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(100)))
                return
            }
            var previousGroup = ""
            visibleRows.forEach { entry ->
                val visited = java.util.Date(entry.visitedAt)
                val key = if (entry.visitedAt > 0L) dateKey.format(visited) else "older"
                val group = when (key) {
                    todayKey -> "TODAY"
                    yesterdayKey -> "YESTERDAY"
                    "older" -> "OLDER"
                    else -> java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(visited).uppercase()
                }
                if (group != previousGroup) {
                    rowsColumn.addView(label(group, 10f, muted, true).apply {
                        letterSpacing = 0.09f
                        setPadding(dp(2), dp(11), 0, dp(5))
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(27)))
                    previousGroup = group
                }
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(5), 0, dp(3), 0)
                    if (entry.url in selectedUrls) setBackgroundColor(selectedBackground)
                }
                val host = runCatching { java.net.URI(entry.url).host.orEmpty() }.getOrDefault("")
                val favicon = label(host.firstOrNull()?.uppercaseChar()?.toString() ?: "•", 11f, accent, true).apply {
                    gravity = Gravity.CENTER
                    this.background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(selectedBackground)
                        cornerRadius = dp(7).toFloat()
                    }
                }
                row.addView(favicon, LinearLayout.LayoutParams(dp(25), dp(25)).apply { rightMargin = dp(9) })
                row.addView(label(entry.url, 12f, foreground), LinearLayout.LayoutParams(0, dp(42), 1f))
                row.addView(label(if (entry.visitedAt > 0L) timeFormat.format(visited) else "", 10f, muted).apply {
                    gravity = Gravity.CENTER_VERTICAL or Gravity.RIGHT
                })
                row.setOnClickListener {
                    if (selectedUrls.isNotEmpty()) {
                        if (!selectedUrls.add(entry.url)) selectedUrls.remove(entry.url)
                        refresh()
                    } else navigate(entry.url)
                }
                row.setOnLongClickListener {
                    if (!selectedUrls.add(entry.url)) selectedUrls.remove(entry.url)
                    refresh()
                    true
                }
                rowsColumn.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(43)))
                rowsColumn.addView(View(this).apply { setBackgroundColor(divider) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
            }
        }

        fun confirmDelete(message: String, action: () -> Boolean) {
            AlertDialog.Builder(this)
                .setTitle("Delete browsing history?")
                .setMessage(message)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete") { _, _ ->
                    runCatching(action).onSuccess { saved ->
                        if (saved) {
                            selectedUrls.clear()
                            refresh()
                            Toast.makeText(this, "Browsing history deleted", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this, "History couldn't be deleted. Please try again.", Toast.LENGTH_LONG).show()
                        }
                    }.onFailure {
                        Toast.makeText(this, "History couldn't be deleted. Please try again.", Toast.LENGTH_LONG).show()
                    }
                }.show()
        }

        val rangePopupContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(9))
            setBackground(android.graphics.drawable.GradientDrawable().apply {
                setColor(surface)
                cornerRadius = dp(15).toFloat()
                setStroke(dp(1), divider)
            })
            elevation = dp(14).toFloat()
        }
        rangePopupContent.addView(label("Clear browsing history", 12f, foreground, true).apply {
            setPadding(dp(3), dp(2), 0, dp(8))
        })
        val rangeOptions = listOf(
            "Last 15 minutes" to 15L * 60_000L,
            "Last hour" to 60L * 60_000L,
            "Last 6 hours" to 6L * 60L * 60_000L,
            "Last 12 hours" to 12L * 60L * 60_000L,
            "Last 24 hours" to 24L * 60L * 60_000L,
            "Last 1 week" to 7L * 24L * 60L * 60_000L,
            "All time" to Long.MAX_VALUE
        )
        val radioGroup = android.widget.RadioGroup(this).apply { orientation = android.widget.RadioGroup.VERTICAL }
        var selectedRange = rangeOptions[4]
        rangeOptions.forEachIndexed { index, option ->
            val radio = android.widget.RadioButton(this).apply {
                text = option.first
                textSize = 12f
                setTextColor(foreground)
                buttonTintList = android.content.res.ColorStateList.valueOf(accent)
                id = View.generateViewId()
                setPadding(dp(2), 0, 0, 0)
            }
            radioGroup.addView(radio, android.widget.RadioGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(34)))
            if (index == 4) radio.isChecked = true
            radio.setOnClickListener { selectedRange = option }
        }
        rangePopupContent.addView(radioGroup)
        val popupButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        val popupCancel = Button(this).apply { text = "Cancel"; isAllCaps = false; textSize = 11f; setTextColor(foreground) }
        val popupDelete = Button(this).apply { text = "Delete"; isAllCaps = false; textSize = 11f; setTextColor(Color.WHITE); backgroundTintList = android.content.res.ColorStateList.valueOf(accent) }
        popupButtons.addView(popupCancel)
        popupButtons.addView(popupDelete)
        rangePopupContent.addView(popupButtons)
        val rangePopup = android.widget.PopupWindow(rangePopupContent, dp(220), ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = true
            elevation = dp(14).toFloat()
        }
        trashButton.setOnClickListener {
            if (selectedUrls.isNotEmpty()) {
                confirmDelete("Delete ${selectedUrls.size} selected history item(s)? Bookmarks and downloads will not be affected.") {
                    history.removeAll(selectedUrls.toList())
                }
            } else if (!rangePopup.isShowing) {
                rangePopup.showAsDropDown(trashButton, -dp(220) + trashButton.width, dp(2))
            }
        }
        popupCancel.setOnClickListener { rangePopup.dismiss() }
        popupDelete.setOnClickListener {
            rangePopup.dismiss()
            val cutoff = selectedRange.second
            val description = selectedRange.first.lowercase()
            confirmDelete("Delete history from $description? This cannot be undone.") {
                if (cutoff == Long.MAX_VALUE) history.clear()
                else {
                    val threshold = System.currentTimeMillis() - cutoff
                    history.removeVisitedSince(threshold)
                }
            }
        }

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(7), dp(2), dp(2))
        }
        val count = label("Normal browsing history", 10f, muted)
        footer.addView(count, LinearLayout.LayoutParams(0, dp(30), 1f))
        val done = Button(this).apply {
            text = "Done"
            isAllCaps = false
            textSize = 12f
            setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(accent)
            setOnClickListener { rangePopup.dismiss(); dialog.dismiss() }
        }
        footer.addView(done)
        page.addView(footer)
        search.addTextChangedListener(simpleWatcher { refresh() })
        closeButton.setOnClickListener { rangePopup.dismiss(); dialog.dismiss() }
        dialog.setContentView(page)
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(background))
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dialog.setOnDismissListener { rangePopup.dismiss() }
        refresh()
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    private fun showDownloads() {
        val scroll = ScrollView(this)
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)) }
        scroll.addView(column)
        fun refresh() {
            column.removeAllViews()
            val items = downloads.all().sortedByDescending { it.createdAt }
            if (items.isEmpty()) { column.addView(TextView(this).apply { text = "No downloads yet."; setPadding(dp(8), dp(16), dp(8), dp(16)) }); return }
            items.forEach { record ->
                val progress = downloads.progress(record)
                val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(10), dp(8), dp(10)) }
                val label = TextView(this).apply {
                    text = "${record.title}\n${record.url}\n${downloadStatusLabel(progress)}"
                    setTextColor(Color.WHITE); textSize = 13f
                }
                row.addView(label)
                if (progress != null && progress.totalBytes > 0 && progress.status == DownloadManager.STATUS_RUNNING) {
                    row.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = 100; this.progress = progress.percent
                    })
                    row.addView(TextView(this).apply { text = "${progress.percent}% · ${formatBytes(progress.downloadedBytes)} / ${formatBytes(progress.totalBytes)}"; setTextColor(Color.LTGRAY) })
                }
                val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                val open = Button(this).apply { text = "Open"; isAllCaps = false; setOnClickListener { openDownload(record) } }
                val activeTransfer = progress?.status == DownloadManager.STATUS_RUNNING ||
                    progress?.status == DownloadManager.STATUS_PENDING || progress?.status == DownloadManager.STATUS_PAUSED
                val cancel = Button(this).apply {
                    text = if (activeTransfer) "Cancel" else "Remove from list"
                    isAllCaps = false
                    setOnClickListener {
                        if (activeTransfer) {
                            AlertDialog.Builder(this@MainActivity).setTitle("Cancel download?")
                                .setMessage("Nova will re-check the transfer before canceling. If Android completes the download between that check and cancellation, the completed file may also be removed. Keep the download if you cannot risk losing it.")
                                .setPositiveButton("Cancel transfer") { _, _ ->
                                    when (downloads.cancelIfActive(record)) {
                                        DownloadCancelResult.CANCELLED -> Toast.makeText(this@MainActivity, "Download cancelled", Toast.LENGTH_SHORT).show()
                                        DownloadCancelResult.ALREADY_FINISHED -> {
                                            downloads.removeRecord(record)
                                            Toast.makeText(this@MainActivity, "Download had finished; its file was kept", Toast.LENGTH_LONG).show()
                                        }
                                        DownloadCancelResult.STOPPED, DownloadCancelResult.NOT_FOUND -> {
                                            downloads.removeRecord(record)
                                            Toast.makeText(this@MainActivity, "No active transfer was found; the file was not removed", Toast.LENGTH_LONG).show()
                                        }
                                        DownloadCancelResult.STILL_ACTIVE, DownloadCancelResult.UNKNOWN ->
                                            Toast.makeText(this@MainActivity, "Android did not confirm cancellation; the transfer remains in the list", Toast.LENGTH_LONG).show()
                                    }
                                    refresh()
                                }.setNegativeButton("Keep download", null).show()
                        } else {
                            downloads.removeRecord(record)
                            refresh()
                        }
                    }
                }
                actions.addView(open, LinearLayout.LayoutParams(0, dp(42), 1f)); actions.addView(cancel, LinearLayout.LayoutParams(0, dp(42), 1f))
                row.addView(actions); column.addView(row)
                val divider = View(this).apply { setBackgroundColor(Color.DKGRAY) }
                column.addView(divider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
            }
        }
        refresh()
        AlertDialog.Builder(this).setTitle("Downloads").setView(scroll).setPositiveButton("Done", null)
            .setNeutralButton("Refresh", null).show().also { dialog ->
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener { refresh() }
            }
    }

    private fun downloadStatusLabel(progress: com.nova.browser.data.DownloadProgress?): String = when (progress?.status) {
        DownloadManager.STATUS_PENDING -> "Queued"
        DownloadManager.STATUS_RUNNING -> "Downloading"
        DownloadManager.STATUS_PAUSED -> "Paused"
        DownloadManager.STATUS_SUCCESSFUL -> "Completed"
        DownloadManager.STATUS_FAILED -> "Failed (reason ${progress.reason})"
        else -> "Status unavailable"
    }
    private fun formatBytes(value: Long): String = when {
        value < 1024 -> "$value B"
        value < 1024 * 1024 -> "%.1f KB".format(value / 1024.0)
        else -> "%.1f MB".format(value / (1024.0 * 1024.0))
    }
    private fun openDownload(record: DownloadRecord) {
        val uri = downloads.resolveContentUri(record)
        if (uri == null) { Toast.makeText(this, "Download is not complete or file is unavailable", Toast.LENGTH_SHORT).show(); return }
        runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, contentResolver.getType(uri) ?: "*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
            .onFailure { Toast.makeText(this, "No app can open this download", Toast.LENGTH_SHORT).show() }
    }


    private fun openPasswordVault() {
        val keyguard = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
        if (!keyguard.isDeviceSecure) {
            AlertDialog.Builder(this)
                .setTitle("Secure your password vault")
                .setMessage("Set a screen lock on this device before storing passwords in Nova.")
                .setPositiveButton("Open security settings") { _, _ ->
                    runCatching { startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)) }
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        val confirmation = runCatching {
            keyguard.createConfirmDeviceCredentialIntent("Unlock Nova password vault", "Confirm your device screen lock")
        }.getOrNull()
        if (confirmation == null) {
            Toast.makeText(this, "Device authentication is unavailable", Toast.LENGTH_LONG).show()
            return
        }
        vaultAuthLauncher.launch(confirmation)
    }

    private fun showPasswordVaultContents() {
        passwordVault.unlock()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(4))
        }
        val list = ListView(this)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val add = Button(this).apply {
            text = "Save login"
            isAllCaps = false
        }
        val autofill = Button(this).apply {
            text = "Enable autofill"
            isAllCaps = false
            setOnClickListener {
                runCatching {
                    startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE,
                        Uri.parse("package:$packageName")))
                }.onFailure {
                    Toast.makeText(this@MainActivity, "Autofill settings are unavailable", Toast.LENGTH_LONG).show()
                }
            }
        }
        actions.addView(add, LinearLayout.LayoutParams(0, dp(44), 1f))
        actions.addView(autofill, LinearLayout.LayoutParams(0, dp(44), 1f))
        box.addView(actions)
        box.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(340)))
        var rows = emptyList<VaultCredential>()
        fun refresh() {
            rows = runCatching { passwordVault.all() }.getOrElse {
                Toast.makeText(this, "Vault could not be opened: ${it.message}", Toast.LENGTH_LONG).show()
                emptyList()
            }
            list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_2, android.R.id.text1,
                rows.map { "${it.origin}\n${it.username}" })
        }
        val dialog = AlertDialog.Builder(this).setTitle("Password vault")
            .setView(box).setPositiveButton("Lock now", null).create()
        vaultDialog = dialog
        add.setOnClickListener { showSaveCredentialDialog(::refresh) }
        list.setOnItemClickListener { _, _, position, _ -> showVaultCredentialActions(rows[position], ::refresh) }
        dialog.setOnDismissListener { if (vaultDialog === dialog) vaultDialog = null }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            passwordVault.lock()
            dialog.dismiss()
        }
        refresh()
    }

    private fun showSaveCredentialDialog(onSaved: () -> Unit) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val currentOrigin = com.nova.browser.data.VaultOrigin.normalize(currentUrl).orEmpty()
        val origin = EditText(this).apply { hint = "Website (https://example.com)"; setText(currentOrigin); isSingleLine = true }
        val username = EditText(this).apply { hint = "Username or email"; isSingleLine = true }
        val password = EditText(this).apply {
            hint = "Password"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
        }
        val generate = Button(this).apply {
            text = "Generate strong password"
            isAllCaps = false
            setOnClickListener {
                password.setText(PasswordGenerator.generate())
                password.setSelection(password.text.length)
            }
        }
        box.addView(origin); box.addView(username); box.addView(password); box.addView(generate)
        AlertDialog.Builder(this).setTitle("Save login").setView(box)
            .setPositiveButton("Save") { _, _ ->
                runCatching { passwordVault.save(origin.text.toString(), username.text.toString(), password.text.toString()) }
                    .onSuccess { Toast.makeText(this, "Login saved in encrypted vault", Toast.LENGTH_SHORT).show(); onSaved() }
                    .onFailure { Toast.makeText(this, it.message ?: "Could not save login", Toast.LENGTH_LONG).show() }
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun showVaultCredentialActions(credential: VaultCredential, onChanged: () -> Unit) {
        AlertDialog.Builder(this).setTitle(credential.origin)
            .setItems(arrayOf("Copy username", "Copy password", "Delete login")) { _, which ->
                when (which) {
                    0 -> copyVaultValue("Nova username", credential.username)
                    1 -> copyVaultValue("Nova password", credential.password)
                    2 -> AlertDialog.Builder(this).setMessage("Delete this saved login?")
                        .setPositiveButton("Delete") { _, _ ->
                            runCatching { passwordVault.remove(credential.id) }
                                .onSuccess { onChanged() }
                                .onFailure { Toast.makeText(this, "Could not delete login", Toast.LENGTH_LONG).show() }
                        }.setNegativeButton("Cancel", null).show()
                }
            }.show()
    }

    private fun copyVaultValue(label: String, value: String) {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(this, "$label copied. Clear your clipboard when finished.", Toast.LENGTH_LONG).show()
    }

    private fun showNovaAccount() {
        accountExecutor.execute {
            val result = runCatching { accountAuth.refreshSession() }
            runOnUiThread {
                if (result.isFailure) {
                    Toast.makeText(this, result.exceptionOrNull()?.message ?: "Could not check Nova account", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val session = result.getOrNull()
                if (session != null) {
                    AlertDialog.Builder(this).setTitle("Nova account")
                        .setMessage("Signed in as ${session.email}\n\nCloud sync encrypts browser data and passwords with a recovery passphrase that you choose. The same passphrase is needed on every device.")
                        .setPositiveButton("Sync now") { _, _ -> showNovaSyncPrompt() }
                        .setNegativeButton("Sign out") { _, _ ->
                            accountExecutor.execute {
                                val signedOut = runCatching { accountAuth.signOut() }
                                BrowserSyncScheduler.disableAndClear(this)
                                runOnUiThread { Toast.makeText(this, if (signedOut.isSuccess) "Signed out" else "Local session cleared", Toast.LENGTH_SHORT).show() }
                            }
                        }.setNeutralButton(if (SyncCredentialStore(this).isAutoSyncEnabled()) "Turn off auto sync" else "Close") { _, _ ->
                            if (SyncCredentialStore(this).isAutoSyncEnabled()) {
                                BrowserSyncScheduler.disableAndClear(this)
                                Toast.makeText(this, "Automatic browser sync disabled and its local recovery key cleared", Toast.LENGTH_LONG).show()
                            }
                        }.show()
                } else showNovaEmailPrompt()
            }
        }
    }

    private fun showNovaSyncPrompt() {
        if (!passwordVault.isUnlocked()) {
            Toast.makeText(this, "Unlock the password vault before syncing browser data and passwords", Toast.LENGTH_LONG).show()
            openPasswordVault()
            return
        }
        data class PreparedSync(
            val localBundle: com.nova.browser.data.EncryptedSyncBundle,
            val remote: com.nova.browser.data.RemoteSyncSnapshot?,
            val remoteBrowser: String?,
            val remoteVault: String?,
            val localBrowser: String,
            val passphraseForAutoSync: CharArray?,
            val userId: String
        )
        val input = EditText(this).apply {
            hint = "Recovery passphrase (12+ characters)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val autoSync = CheckBox(this).apply {
            text = "Enable automatic browser sync on this phone (about every 6 hours)"
            setTextColor(Color.WHITE)
            isChecked = SyncCredentialStore(this@MainActivity).isAutoSyncEnabled()
        }
        val syncForm = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
            addView(autoSync)
            addView(TextView(this@MainActivity).apply {
                text = "If enabled, the recovery passphrase is stored only as Android-Keystore-protected ciphertext. Automatic sync merges bookmarks, history and normal tabs; password-vault sync remains manual."
                setTextColor(Color.LTGRAY); textSize = 12f
            })
        }
        AlertDialog.Builder(this).setTitle("Encrypt Nova sync")
            .setMessage("Create a strong passphrase on your first sync. Enter the same passphrase on every device. Nova does not upload the passphrase or plaintext data. Keep it safe: it cannot be recovered if lost.")
            .setView(syncForm)
            .setPositiveButton("Continue") { _, _ ->
                val passphrase = CharArray(input.text.length) { index -> input.text[index] }
                val autoSyncRequested = autoSync.isChecked
                input.text.clear()
                if (passphrase.size < 12) {
                    passphrase.fill('\u0000')
                    Toast.makeText(this, "Use at least 12 characters", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                accountExecutor.execute {
                    val result = try {
                        runCatching {
                            val localBrowser = syncCodec.exportBrowserSnapshot()
                            val localVault = syncCodec.exportVaultSnapshot()
                            val encryptedLocal = RecoverableSyncCrypto.encrypt(localBrowser, localVault, passphrase)
                            val remote = syncRepository.download()
                            val remotePlain = remote?.let { RecoverableSyncCrypto.decrypt(it.bundle, passphrase) }
                            val userId = accountAuth.currentSession()?.userId
                                ?: throw IllegalStateException("Sign in to Nova before syncing")
                            if (!autoSyncRequested) BrowserSyncScheduler.disableAndClear(this)
                            PreparedSync(
                                encryptedLocal, remote, remotePlain?.first, remotePlain?.second,
                                localBrowser, if (autoSyncRequested) passphrase.copyOf() else null, userId
                            )
                        }
                    } finally {
                        passphrase.fill('\u0000')
                    }
                    runOnUiThread {
                        result.onSuccess { prepared ->
                            if (prepared.remote == null) {
                                accountExecutor.execute {
                                    val uploaded = runCatching { syncRepository.upload(prepared.localBundle, null) }
                                    val autoSyncSetup = if (uploaded.isSuccess && autoSyncRequested) runCatching {
                                        val secret = prepared.passphraseForAutoSync ?: error("Missing recovery passphrase")
                                        SyncCredentialStore(this).save(secret)
                                        com.nova.browser.data.BrowserSyncDeletionJournal(this, prepared.userId).acknowledge(prepared.localBrowser)
                                        BrowserSyncScheduler.enable(this)
                                    } else null
                                    prepared.passphraseForAutoSync?.fill('\u0000')
                                    runOnUiThread {
                                        val message = when {
                                            uploaded.isFailure -> uploaded.exceptionOrNull()?.message ?: "Sync upload failed"
                                            autoSyncRequested && autoSyncSetup?.isFailure == true -> "Encrypted backup uploaded, but automatic sync could not be enabled: ${autoSyncSetup.exceptionOrNull()?.message}"
                                            autoSyncRequested -> "Encrypted Nova backup uploaded; automatic sync enabled"
                                            else -> "Encrypted Nova backup uploaded"
                                        }
                                        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                                    }
                                }
                            } else {
                                showNovaSyncConflict(
                                    prepared.localBundle, prepared.remote.updatedAt,
                                    prepared.remoteBrowser.orEmpty(), prepared.remoteVault.orEmpty(), autoSyncRequested,
                                    prepared.localBrowser, prepared.passphraseForAutoSync, prepared.userId
                                )
                            }
                        }.onFailure { error ->
                            val message = if (error is javax.crypto.AEADBadTagException) {
                                "That recovery passphrase did not unlock the cloud backup. Check it and try again."
                            } else error.message ?: "Could not prepare encrypted sync"
                            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showNovaSyncConflict(
        localBundle: com.nova.browser.data.EncryptedSyncBundle,
        remoteUpdatedAt: String,
        remoteBrowser: String,
        remoteVault: String,
        autoSyncRequested: Boolean,
        localBrowserSnapshot: String,
        autoSyncPassphrase: CharArray?,
        userId: String
    ) {
        val dialog = AlertDialog.Builder(this).setTitle("Cloud backup already exists")
            .setMessage("Choose which copy to keep. Upload replaces the cloud snapshot with this phone. Restore replaces this phone's bookmarks, history, settings, normal tabs and password vault with the cloud copy. No automatic merge is attempted.")
            .setPositiveButton("Upload this phone") { _, _ ->
                val passphraseForUpload = autoSyncPassphrase?.copyOf()
                accountExecutor.execute {
                    val result = runCatching { syncRepository.upload(localBundle, remoteUpdatedAt) }
                    val autoSyncSetup = if (result.isSuccess && autoSyncRequested) runCatching {
                        val secret = passphraseForUpload ?: error("Missing recovery passphrase")
                        SyncCredentialStore(this).save(secret)
                        com.nova.browser.data.BrowserSyncDeletionJournal(this, userId).acknowledge(localBrowserSnapshot)
                        BrowserSyncScheduler.enable(this)
                    } else null
                    passphraseForUpload?.fill('\u0000')
                    runOnUiThread {
                        val message = when {
                            result.isFailure -> result.exceptionOrNull()?.message ?: "Sync conflict; download again"
                            autoSyncRequested && autoSyncSetup?.isFailure == true -> "Backup updated, but automatic sync could not be enabled: ${autoSyncSetup.exceptionOrNull()?.message}"
                            autoSyncRequested -> "Encrypted Nova backup updated; automatic sync enabled"
                            else -> "Encrypted Nova backup updated"
                        }
                        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Restore cloud copy") { _, _ ->
                val passphraseForRestore = autoSyncPassphrase?.copyOf()
                val restored = runCatching {
                    syncCodec.validateBrowserSnapshot(remoteBrowser)
                    syncCodec.validateVaultSnapshot(remoteVault)
                    syncCodec.importSnapshots(remoteBrowser, remoteVault)
                }
                val autoSyncSetup = if (restored.isSuccess && autoSyncRequested) runCatching {
                    val secret = passphraseForRestore ?: error("Missing recovery passphrase")
                    SyncCredentialStore(this).save(secret)
                    com.nova.browser.data.BrowserSyncDeletionJournal(this, userId).acknowledge(remoteBrowser)
                    BrowserSyncScheduler.enable(this)
                } else null
                passphraseForRestore?.fill('\u0000')
                restored.onSuccess {
                    val message = when {
                        !autoSyncRequested -> "Cloud data restored"
                        autoSyncSetup?.isFailure == true -> "Cloud data restored, but automatic sync could not be enabled: ${autoSyncSetup.exceptionOrNull()?.message}"
                        else -> "Cloud data restored; automatic sync enabled"
                    }
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                    recreate()
                }.onFailure { error ->
                    Toast.makeText(this, error.message ?: "Could not restore cloud data", Toast.LENGTH_LONG).show()
                }
            }.setNeutralButton("Cancel", null).create()
        dialog.setOnDismissListener { autoSyncPassphrase?.fill('\u0000') }
        dialog.show()
    }

    private fun showNovaEmailPrompt() {
        val input = EditText(this).apply {
            hint = "Email address"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setSingleLine(true)
        }
        AlertDialog.Builder(this).setTitle("Sign in to Nova")
            .setMessage("Nova will send a six-digit verification code to your email.")
            .setView(input)
            .setPositiveButton("Send code") { _, _ ->
                val email = input.text.toString().trim()
                accountExecutor.execute {
                    val sent = runCatching { accountAuth.requestEmailCode(email) }
                    runOnUiThread {
                        if (sent.isSuccess) showNovaCodePrompt(email)
                        else Toast.makeText(this, sent.exceptionOrNull()?.message ?: "Could not send the code", Toast.LENGTH_LONG).show()
                    }
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showNovaCodePrompt(email: String) {
        val input = EditText(this).apply {
            hint = "Six-digit code"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
        }
        AlertDialog.Builder(this).setTitle("Verify email")
            .setMessage("Enter the code sent to $email")
            .setView(input)
            .setPositiveButton("Verify") { _, _ ->
                val code = input.text.toString()
                accountExecutor.execute {
                    val verified = runCatching { accountAuth.verifyEmailCode(email, code) }
                    runOnUiThread {
                        if (verified.isSuccess) Toast.makeText(this, "Signed in as ${verified.getOrNull()?.email}", Toast.LENGTH_LONG).show()
                        else Toast.makeText(this, verified.exceptionOrNull()?.message ?: "Verification failed", Toast.LENGTH_LONG).show()
                    }
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showReaderView() {
        if (!currentUrl.startsWith("https://") && !currentUrl.startsWith("http://")) {
            Toast.makeText(this, "Open a webpage before using Reader view", Toast.LENGTH_SHORT).show()
            return
        }
        val sourceTabId = tabManager.activeTabId
        val dialogContent = TextView(this).apply {
            text = "Extracting readable page text…"
            textSize = 16f
            setTextColor(Color.WHITE)
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }
        val scroll = ScrollView(this).apply { addView(dialogContent) }
        val dialog = AlertDialog.Builder(this).setTitle("Reader view")
            .setView(scroll).setPositiveButton("Close", null).create()
        dialog.show()
        browser.extractPageText { extracted -> runOnUiThread {
            if (isFinishing || isDestroyed || tabManager.activeTabId != sourceTabId || !dialog.isShowing) return@runOnUiThread
            val clean = extracted?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
            dialogContent.text = if (clean.isBlank()) {
                "Readable text is unavailable for this page or engine session. Try reloading the page and opening Reader view again."
            } else clean
        } }
    }

    private fun confirmTranslateCurrentPage() {
        if (!currentUrl.startsWith("https://") && !currentUrl.startsWith("http://")) return
        AlertDialog.Builder(this).setTitle("Translate this page?")
            .setMessage("Nova will open Google Translate with this page address. Google may fetch the page and receive its URL. Continue only if you are comfortable sharing it.")
            .setPositiveButton("Continue") { _, _ ->
                val target = "https://translate.google.com/translate?sl=auto&tl=en&u=" +
                    java.net.URLEncoder.encode(currentUrl, "UTF-8")
                navigate(target)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showFirewallSettings() {
        BrowserFirewallRuntimeState.initialize(this)
        val initialFirewallEnabled = BrowserFirewallRuntimeState.isEnabled()
        val repository = FirewallRuleRepository(this)
        val enabled = CheckBox(this).apply {
            text = "Enable Nova Firewall"
            isChecked = initialFirewallEnabled
            textSize = 15f
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val description = TextView(this).apply {
            text = "Nova Firewall controls requests made by the browser. It does not filter traffic from other apps or create an Android-wide VPN. Domain rules apply to the selected host and its subdomains; the most specific rule wins."
            textSize = 12f
            setPadding(dp(8), dp(2), dp(8), dp(10))
        }
        val rulesPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun renderRules() {
            rulesPanel.removeAllViews()
            val rules = repository.rules(forceRefresh = true)
            if (repository.hasReadFailure()) {
                rulesPanel.addView(TextView(this).apply {
                    text = "Saved firewall rules could not be read. Nova is retaining the last known rules in memory; avoid editing rules until storage recovers."
                    textSize = 12f
                    setTextColor(android.graphics.Color.RED)
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                })
            } else if (rules.isEmpty()) {
                rulesPanel.addView(TextView(this).apply {
                    text = "No custom domain rules yet."
                    textSize = 13f
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                })
            }
            rules.forEach { rule ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(5), dp(4), dp(5))
                }
                val title = TextView(this).apply {
                    text = "${rule.action.name}  ${rule.host}"
                    textSize = 13f
                }
                row.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
                val remove = TextView(this).apply {
                    text = "Remove"
                    textSize = 12f
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    setOnClickListener {
                        if (repository.removeRule(rule.host)) renderRules()
                        else Toast.makeText(this@MainActivity, "Could not remove this firewall rule", Toast.LENGTH_SHORT).show()
                    }
                }
                row.addView(remove)
                rulesPanel.addView(row)
            }
        }
        fun promptRule(action: FirewallRuleAction) {
            val input = EditText(this).apply {
                hint = "example.com"
                setSingleLine(true)
                setPadding(dp(18), dp(12), dp(18), dp(12))
            }
            AlertDialog.Builder(this)
                .setTitle(if (action == FirewallRuleAction.BLOCK) "Block a domain" else "Allow a domain")
                .setMessage("Enter a hostname only. Do not include https://, a path, or a port.")
                .setView(input)
                .setPositiveButton("Save") { _, _ ->
                    val host = FirewallRuleRepository.normalizeDomain(input.text.toString())
                    if (host == null) {
                        Toast.makeText(this, "Enter a valid domain name", Toast.LENGTH_LONG).show()
                    } else if (!repository.addRule(host, action)) {
                        Toast.makeText(this, "Could not save the rule (maximum 250 rules)", Toast.LENGTH_LONG).show()
                    } else {
                        renderRules()
                        Toast.makeText(this, "${action.name} rule saved for $host", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        actions.addView(Button(this).apply {
            text = "Block domain"
            isAllCaps = false
            setOnClickListener { promptRule(FirewallRuleAction.BLOCK) }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(Button(this).apply {
            text = "Allow exception"
            isAllCaps = false
            setOnClickListener { promptRule(FirewallRuleAction.ALLOW) }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(6), dp(14), dp(6))
            addView(enabled)
            addView(description)
            addView(TextView(this@MainActivity).apply {
                text = "CUSTOM DOMAIN RULES"
                textSize = 11f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(dp(8), dp(8), dp(8), dp(4))
            })
            addView(actions)
            addView(rulesPanel)
            addView(TextView(this@MainActivity).apply {
                text = "Coverage: Cefrium filters top-level and HTTP(S) subresource requests. GeckoView (including Private and Guest) uses a built-in blocking request extension for HTTP(S) subresources plus native top-level navigation checks. If the Gecko request bridge cannot initialise, subresource requests are denied."
                textSize = 11f
                setPadding(dp(8), dp(12), dp(8), dp(8))
            })
        }
        renderRules()
        val scroll = ScrollView(this).apply { addView(content) }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Nova Firewall")
            .setView(scroll)
            .setPositiveButton("Save", null)
            .setNegativeButton("Close", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (enabled.isChecked != initialFirewallEnabled &&
                    !BrowserFirewallRuntimeState.setEnabled(this, enabled.isChecked)) {
                    Toast.makeText(this, "Firewall setting could not be saved", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                Toast.makeText(this, if (enabled.isChecked) "Nova Firewall enabled" else "Nova Firewall disabled", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun showSitePrivacySettings() {
        val host = runCatching { URI(currentUrl).host?.lowercase()?.trimEnd('.') }.getOrNull()
        if (host.isNullOrBlank() || host == "localhost" || !host.contains('.')) {
            Toast.makeText(this, "Open a normal website before changing site privacy settings", Toast.LENGTH_LONG).show()
            return
        }
        if (tabManager.active()?.mode != TabMode.NORMAL || browser !is CefriumBrowserEngine) {
            Toast.makeText(this, "Per-site controls are currently supported on normal Cefrium tabs", Toast.LENGTH_LONG).show()
            return
        }
        val defaults = settings.read()
        val site = com.nova.browser.data.SiteProtectionRepository(this).read(
            host, defaults.trackingProtection, true
        )
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        box.addView(TextView(this).apply {
            text = "These controls apply to $host in normal Cefrium tabs. Other sites keep their own settings."
            setTextColor(Color.LTGRAY); textSize = 13f
        })
        val javascript = CheckBox(this).apply {
            text = "Allow JavaScript on this site"
            setTextColor(Color.WHITE); isChecked = site.javascriptEnabled
        }
        val trackers = CheckBox(this).apply {
            text = "Block ads and trackers on this site"
            setTextColor(Color.WHITE); isChecked = site.trackingProtectionEnabled
        }
        box.addView(javascript); box.addView(trackers)
        AlertDialog.Builder(this).setTitle("Site privacy · $host").setView(box)
            .setPositiveButton("Save") { _, _ ->
                com.nova.browser.data.SiteProtectionRepository(this).save(host, javascript.isChecked, trackers.isChecked)
                (browser as? CefriumBrowserEngine)?.reload()
                Toast.makeText(this, "Site privacy settings saved for $host", Toast.LENGTH_SHORT).show()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showSettings() {
        NovaSettingsHub(this) { action ->
            when (action) {
                "home" -> navigate(settings.read().homePage)
                "default_browser" -> openDefaultBrowserSettings()
                "appearance" -> showAppearanceSettings()
                "search" -> chooseSearchProvider()
                "protection" -> showProtectionSettings()
                "site_privacy" -> showSitePrivacySettings()
                "vault" -> openPasswordVault()
                "tabs" -> showTabs()
                "compact_tab_selector" -> showCompactTabSelectorSettings()
                "downloads" -> showDownloads()
                "ai" -> showAiAssistant()
                "api_keys" -> showAiKeyManager()
                "account" -> showNovaAccount()
                "history" -> showHistory()
                "bookmarks" -> showBookmarks()
                "reading_list" -> showReadingList()
                "offline" -> showOfflinePages()
                "about" -> showAboutNova()
            }
        }.show()
    }

    private fun showCompactTabSelectorSettings() {
        val purple = Color.rgb(155, 134, 200)
        // AlertDialog follows the Android system theme, not the start-page theme.
        val isLight = !resources.configuration.isNightModeActive
        val foreground = if (isLight) Color.rgb(44, 39, 52) else Color.rgb(239, 235, 246)
        val secondary = if (isLight) Color.rgb(105, 98, 116) else Color.rgb(183, 175, 196)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
        }
        val labels = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        labels.addView(TextView(this).apply {
            text = "Compact tab selector"
            textSize = 16f
            setTextColor(foreground)
        })
        labels.addView(TextView(this).apply {
            text = "Show tabs above the address bar"
            textSize = 12f
            setTextColor(secondary)
        })
        row.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val toggle = Switch(this).apply {
            isChecked = settings.read().compactTabSelectorEnabled
            contentDescription = "Compact tab selector"
            thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            trackTintList = android.content.res.ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(purple, if (isLight) Color.rgb(205, 201, 211) else Color.rgb(91, 85, 101))
            )
        }
        row.addView(toggle, LinearLayout.LayoutParams(dp(52), dp(48)))
        row.setOnClickListener { toggle.isChecked = !toggle.isChecked }
        AlertDialog.Builder(this)
            .setTitle("Tab layout")
            .setView(row)
            .setPositiveButton("Done") { _, _ ->
                settings.update { it.copy(compactTabSelectorEnabled = toggle.isChecked) }
                updateCompactTabStrip()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAppearanceSettings() {
        val themes = listOf(
            com.nova.browser.data.HomePageTheme.KALI_DRAGON,
            com.nova.browser.data.HomePageTheme.LIGHT
        )
        val current = settings.read()
        val selector = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                themes.map { it.label }
            )
            setSelection(themes.indexOf(current.homePageTheme).coerceAtLeast(0))
        }
        AlertDialog.Builder(this)
            .setTitle("New tab appearance")
            .setMessage("Choose the appearance used by Nova's start page.")
            .setView(selector)
            .setPositiveButton("Save") { _, _ ->
                val selected = themes.getOrElse(selector.selectedItemPosition) { current.homePageTheme }
                runCatching { settings.update { it.copy(homePageTheme = selected) } }
                    .onSuccess {
                        if (currentUrl == NOVA_HOME_URL) navigate(NOVA_HOME_URL)
                        Toast.makeText(this, "New tab appearance saved", Toast.LENGTH_SHORT).show()
                    }
                    .onFailure {
                        Toast.makeText(this, "Appearance could not be saved", Toast.LENGTH_LONG).show()
                    }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openDefaultBrowserSettings() {
        runCatching {
            startActivity(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        }.onFailure {
            Toast.makeText(this, "Default-app settings are unavailable on this device", Toast.LENGTH_LONG).show()
        }
    }

    private fun showAboutNova() {
        AlertDialog.Builder(this)
            .setTitle("About Nova")
            .setMessage("Nova Browser\nVersion ${BuildConfig.VERSION_NAME}\n\nA privacy-focused browser with separate Normal, Private and Guest browsing modes.")
            .setPositiveButton("Done", null)
            .show()
    }

    private fun showProtectionSettings() {
        val current = settings.read()
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_NO
        val page = if (night) Color.rgb(16, 17, 24) else Color.rgb(247, 248, 252)
        val surface = if (night) Color.rgb(27, 29, 40) else Color.WHITE
        val primaryText = if (night) Color.rgb(245, 246, 252) else Color.rgb(27, 29, 42)
        val secondaryText = if (night) Color.WHITE else Color.rgb(105, 111, 130)
        val outline = if (night) Color.rgb(55, 58, 75) else Color.rgb(226, 229, 238)
        val accent = Color.rgb(155, 134, 200)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(18))
            setBackgroundColor(page)
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setPadding(0, 0, 0, dp(4))
            addView(root)
        }
        root.addView(TextView(this).apply {
            text = "Protection and connection"
            textSize = 22f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(primaryText)
            setPadding(dp(2), dp(2), dp(2), dp(3))
        })
        root.addView(TextView(this).apply {
            text = "Control browser privacy, DNS, data use and proxy routing."
            textSize = 13f
            setTextColor(secondaryText)
            setPadding(dp(2), 0, dp(2), dp(16))
        })

        fun section(title: String, description: String, content: LinearLayout.() -> Unit) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(surface)
                    cornerRadius = dp(18).toFloat()
                    setStroke(dp(1), outline)
                }
                setPadding(dp(16), dp(14), dp(16), dp(12))
            }
            card.addView(TextView(this).apply {
                text = title
                textSize = 15f
                includeFontPadding = false
                gravity = android.view.Gravity.START
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(primaryText)
            })
            card.addView(TextView(this).apply {
                text = description
                textSize = 12f
                includeFontPadding = false
                gravity = android.view.Gravity.START
                setTextColor(secondaryText)
                setPadding(0, dp(5), 0, dp(12))
            })
            card.content()
            val params = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
            root.addView(card, params)
        }

        fun field(label: String, value: String, hint: String, uri: Boolean = false): EditText {
            val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            wrap.addView(TextView(this).apply {
                text = label
                textSize = 12f
                includeFontPadding = false
                gravity = android.view.Gravity.START
                setTextColor(secondaryText)
                setPadding(dp(2), dp(4), 0, dp(6))
            })
            val edit = EditText(this).apply {
                this.hint = hint
                setText(value)
                textSize = 14f
                includeFontPadding = false
                gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
                setTextColor(primaryText)
                setHintTextColor(secondaryText)
                setSingleLine(true)
                inputType = if (uri) android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
                    else android.text.InputType.TYPE_CLASS_TEXT
                setPadding(dp(12), dp(9), dp(12), dp(9))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(if (night) Color.rgb(20, 22, 31) else Color.rgb(250, 250, 253))
                    cornerRadius = dp(11).toFloat()
                    setStroke(dp(1), outline)
                }
            }
            wrap.addView(edit, LinearLayout.LayoutParams(-1, -2))
            return edit.also { it.tag = wrap }
        }

        fun addField(container: LinearLayout, edit: EditText) {
            val wrapper = edit.tag as? LinearLayout ?: return
            container.addView(wrapper, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }

        fun selector(label: String, entries: List<String>, selected: Int): Spinner {
            val wrapper = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            wrapper.addView(TextView(this).apply {
                text = label
                textSize = 12f
                includeFontPadding = false
                gravity = android.view.Gravity.START
                setTextColor(secondaryText)
                setPadding(dp(2), dp(4), 0, dp(6))
            })
            val themedAdapter = object : ArrayAdapter<String>(
                this@MainActivity, android.R.layout.simple_spinner_item, entries
            ) {
                init { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

                override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup): android.view.View {
                    return (super.getView(position, convertView, parent) as TextView).apply {
                        setTextColor(primaryText)
                        textSize = 14f
                        gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
                        setPadding(dp(8), dp(8), dp(8), dp(8))
                    }
                }

                override fun getDropDownView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup): android.view.View {
                    return (super.getDropDownView(position, convertView, parent) as TextView).apply {
                        setTextColor(primaryText)
                        textSize = 14f
                        gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        setBackgroundColor(surface)
                    }
                }
            }
            val spinner = Spinner(this).apply {
                adapter = themedAdapter
                setSelection(selected.coerceIn(0, (entries.size - 1).coerceAtLeast(0)))
                backgroundTintList = android.content.res.ColorStateList.valueOf(accent)
            }
            wrapper.addView(spinner)
            spinner.tag = wrapper
            return spinner
        }

        fun addSelector(container: LinearLayout, spinner: Spinner) {
            val wrapper = spinner.tag as? LinearLayout ?: return
            container.addView(wrapper, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }

        fun toggle(container: LinearLayout, label: String, detail: String, checked: Boolean): CheckBox {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(5), 0, dp(7))
            }
            val check = CheckBox(this).apply {
                text = label
                textSize = 14f
                includeFontPadding = false
                gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
                setTextColor(primaryText)
                isChecked = checked
                minHeight = dp(44)
                buttonTintList = android.content.res.ColorStateList.valueOf(accent)
                setPadding(0, 0, 0, 0)
            }
            row.addView(check)
            row.addView(TextView(this).apply {
                text = detail
                textSize = 11f
                includeFontPadding = false
                gravity = android.view.Gravity.START
                setTextColor(secondaryText)
                // Match the checkbox label's real text start, including its platform button drawable.
                setPadding(check.compoundPaddingLeft, 0, dp(4), 0)
            })
            container.addView(row, LinearLayout.LayoutParams(-1, -2))
            return check
        }

        var dataSaver = CheckBox(this)
        var oneVpn = CheckBox(this)
        val dataSaverStatsRepo = com.nova.browser.engine.DataSaverStatsRepository(this)
        val dataSaverSummary = TextView(this).apply {
            textSize = 12f
            setTextColor(secondaryText)
            setPadding(dp(4), 0, dp(4), dp(8))
        }
        fun refreshDataSaverSummary() {
            val s = dataSaverStatsRepo.snapshot()
            dataSaverSummary.text = "Data Saver stats (Cefrium Normal): " +
                "Session ${formatBytes(s.sessionReceivedBytes)} received, ${s.sessionBlockedRequests} blocked · " +
                "Total ${formatBytes(s.totalReceivedBytes)} received, ${s.totalBlockedRequests} blocked"
        }
        refreshDataSaverSummary()
        section("Performance & connection", "Control data use and the optional proxy for regular browsing.") {
            dataSaver = toggle(this, "Data Saver", "Blocks images, media and prefetches in normal Cefrium tabs.", current.dataSaver)
            addView(dataSaverSummary)
            val resetDataSaverButton = Button(this@MainActivity).apply {
                text = "Reset Data Saver counters"
                isAllCaps = false
            }
            resetDataSaverButton.setOnClickListener {
                resetDataSaverButton.isEnabled = false
                resetDataSaverButton.text = "Saving Data Saver reset…"
                dataSaverStatsRepo.reset { persisted ->
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            resetDataSaverButton.isEnabled = true
                            resetDataSaverButton.text = "Reset Data Saver counters"
                            refreshDataSaverSummary()
                            val message = if (persisted) {
                                "Data Saver counters reset"
                            } else {
                                "Counters cleared for this session, but Nova could not save the reset."
                            }
                            Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                        }
                    }
                }
                Toast.makeText(this@MainActivity, "Saving Data Saver reset…", Toast.LENGTH_SHORT).show()
                refreshDataSaverSummary()
            }
            addView(resetDataSaverButton)
            oneVpn = toggle(this, "1VPN browser proxy", "Routes normal tabs through 1VPN in both Cefrium and GeckoView.", current.oneVpnEnabled)
        }

        var trackingProtection = CheckBox(this)
        var globalPrivacyControl = CheckBox(this)
        var fingerprintingProtection = CheckBox(this)
        var secureDns = CheckBox(this)
        var strictDns = CheckBox(this)
        val dnsProviders = listOf(
            "Cloudflare" to "https://cloudflare-dns.com/dns-query",
            "Google Public DNS" to "https://dns.google/dns-query",
            "Quad9" to "https://dns.quad9.net/dns-query",
            "AdGuard DNS" to "https://dns.adguard-dns.com/dns-query",
            "Mullvad DNS" to "https://dns.mullvad.net/dns-query",
            "Control D" to "https://freedns.controld.com/p0"
        )
        val customDnsIndex = dnsProviders.size
        val selectedDnsIndex = dnsProviders.indexOfFirst { it.second == current.secureDnsUrl }
            .let { if (it >= 0) it else customDnsIndex }
        val dnsProvider = selector("DNS provider", dnsProviders.map { it.first } + "Custom", selectedDnsIndex)
        val resolver = field("Custom DNS URL", if (selectedDnsIndex == customDnsIndex) current.secureDnsUrl else "", "https://example.com/dns-query", true)
        (resolver.tag as? LinearLayout)?.visibility = if (selectedDnsIndex == customDnsIndex) View.VISIBLE else View.GONE
        dnsProvider.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                (resolver.tag as? LinearLayout)?.visibility = if (position == customDnsIndex) View.VISIBLE else View.GONE
            }
        }
        section("Privacy & protection", "Protection is applied by the browser engine where supported.") {
            trackingProtection = toggle(this, "Block ads and trackers", "Uses GeckoView protection and Cefrium filter lists.", current.trackingProtection)
            globalPrivacyControl = toggle(this, "Send Global Privacy Control", "Exposes the preference to supported page scripts; a Sec-GPC request header is not added to every request.", current.globalPrivacyControl)
            fingerprintingProtection = toggle(this, "Reduce fingerprinting", "Best-effort reduction of common JavaScript fingerprinting signals in Cefrium.", current.fingerprintingProtection)
            secureDns = toggle(this, "Use Secure DNS", "Resolve DNS through an encrypted HTTPS resolver.", current.secureDnsEnabled)
            strictDns = toggle(this, "Strict DNS mode", "Do not fall back to the system resolver if the custom resolver fails.", current.secureDnsStrict)
            addSelector(this, dnsProvider)
            addField(this, resolver)
            addView(TextView(this@MainActivity).apply {
                text = "Choose a provider or select Custom to enter your own HTTPS DNS resolver. Strict mode will not fall back to your system DNS if the selected resolver fails."
                textSize = 11f
                includeFontPadding = false
                gravity = android.view.Gravity.START
                setTextColor(secondaryText)
                setPadding(dp(2), dp(2), dp(2), dp(6))
            })
        }

        section("Mode & protection notes", "Know which network route each browsing mode uses.") {
            addView(TextView(this@MainActivity).apply {
                text = "• Normal tabs use Cefrium by default. 1VPN is available only on Cefrium and uses its authenticated HTTPS proxy. GeckoView normal tabs use a direct connection.\n\n• Private tabs use isolated GeckoView with a direct connection and do not use Tor or 1VPN.\n\n• Guest mode uses isolated GeckoView + Tor. If Tor is unavailable, Guest mode must not silently fall back to a direct connection.\n\n• 1VPN is browser-only and does not protect other apps on your phone."
                textSize = 12f
                includeFontPadding = false
                gravity = android.view.Gravity.START
                setTextColor(secondaryText)
                setLineSpacing(dp(3).toFloat(), 1f)
            })
        }

        val dialogTitle = TextView(this).apply {
            text = "Privacy & protection"
            textSize = 20f
            includeFontPadding = false
            gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(primaryText)
            setPadding(dp(24), dp(20), dp(24), dp(12))
            setBackgroundColor(surface)
        }
        val dialog = AlertDialog.Builder(this)
            .setCustomTitle(dialogTitle)
            .setView(scroll)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply {
                setTextColor(primaryText)
                setOnClickListener {
                    val selectedDnsIndex = dnsProvider.selectedItemPosition
                    val dnsUrl = if (selectedDnsIndex in dnsProviders.indices) {
                        dnsProviders[selectedDnsIndex].second
                    } else {
                        resolver.text.toString().trim()
                    }
                    val validDns = runCatching {
                        URI(dnsUrl).let { it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null }
                    }.getOrDefault(false)
                    if (!validDns) {
                        resolver.error = "Enter a valid HTTPS DNS resolver URL"
                        resolver.requestFocus()
                        return@setOnClickListener
                    }
                    val next = settings.update { it.copy(
                        dataSaver = dataSaver.isChecked,
                        oneVpnEnabled = oneVpn.isChecked,
                        trackingProtection = trackingProtection.isChecked,
                        globalPrivacyControl = globalPrivacyControl.isChecked,
                        fingerprintingProtection = fingerprintingProtection.isChecked,
                        secureDnsEnabled = secureDns.isChecked,
                        secureDnsUrl = dnsUrl,
                        secureDnsStrict = strictDns.isChecked
                    ) }
                    val privacyChanged = current.dataSaver != next.dataSaver ||
                        current.trackingProtection != next.trackingProtection ||
                        current.globalPrivacyControl != next.globalPrivacyControl ||
                        current.fingerprintingProtection != next.fingerprintingProtection ||
                        current.secureDnsEnabled != next.secureDnsEnabled || current.secureDnsUrl != next.secureDnsUrl ||
                        current.secureDnsStrict != next.secureDnsStrict || current.oneVpnEnabled != next.oneVpnEnabled
                    if (privacyChanged && !restartLiveSessionsForPrivacyChange { settings.update { current } }) return@setOnClickListener
                    val savedMessage = when {
                        current.dataSaver != next.dataSaver && next.dataSaver -> "Data Saver enabled for Cefrium normal tabs"
                        current.dataSaver != next.dataSaver -> "Data Saver disabled"
                        current.oneVpnEnabled != next.oneVpnEnabled -> if (next.oneVpnEnabled) "1VPN enabled for regular tabs" else "1VPN disabled"
                        current.secureDnsEnabled != next.secureDnsEnabled -> if (next.secureDnsEnabled) "Secure DNS enabled" else "Secure DNS disabled"
                        else -> "Settings saved"
                    }
                    Toast.makeText(this@MainActivity, savedMessage, Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                }
            }
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(primaryText)
        }
        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(surface))
    }

    private fun restartLiveSessionsForPrivacyChange(rollbackSettings: () -> Unit): Boolean {
        val activeId = tabManager.activeTabId ?: return true
        val failed = mutableListOf<String>()
        engines.entries.toList().forEach { (id, engine) ->
            runCatching { engine.setActive(false) }
            if (runCatching { engine.close() }.isSuccess) engines.remove(id, engine) else {
                failed += id
                if (id == activeId) runCatching { engine.setActive(true) }
            }
        }
        if (failed.isNotEmpty()) {
            // Never show a new 1VPN/Tor route label for an engine that kept its old route.
            rollbackSettings()
            browserContainer.removeAllViews()
            runCatching { selectTab(activeId) }
            Toast.makeText(this, "Privacy settings were not applied because an engine could not close safely. Previous routing settings were restored.", Toast.LENGTH_LONG).show()
            return false
        }
        browserContainer.removeAllViews()
        val restarted = selectTab(activeId)
        if (!restarted) {
            rollbackSettings()
            // Any engine created during the failed restart may have captured the
            // rejected routing settings. Retire or quarantine every such instance
            // before restoring the active tab under the rolled-back settings.
            engines.toList().forEach { (id, engine) -> discardEngineAfterFailedActivation(id, engine) }
            splitSecondaryTabId = null
            browserContainer.removeAllViews()
            runCatching { selectTab(activeId) }
            Toast.makeText(this, "Nova could not restart the browser with the new settings. Previous routing settings were restored; Split View was closed for safety.", Toast.LENGTH_LONG).show()
            return false
        }
        return true
    }

    private fun chooseSearchProvider() {
        val providers = SearchProvider.values()
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, providers.map { it.label })
            setSelection(providers.indexOf(settings.read().searchProvider))
        }
        AlertDialog.Builder(this).setTitle("Search provider").setView(spinner)
            .setPositiveButton("Save") { _, _ ->
                val selected = providers[spinner.selectedItemPosition]
                settings.update { it.copy(searchProvider = selected) }
                providerButton.text = selected.label.take(3).uppercase()
                if (currentUrl == NOVA_HOME_URL) navigate(NOVA_HOME_URL)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun shareCurrentPage() {
        val tab = tabManager.active() ?: return
        if (currentUrl == NOVA_HOME_URL || !(currentUrl.startsWith("https://") || currentUrl.startsWith("http://"))) {
            Toast.makeText(this, "Open a web page before sending it with Nova Flow", Toast.LENGTH_SHORT).show()
            return
        }
        val noteInput = EditText(this).apply { hint = "Add an optional note (not saved by Nova)"; minLines = 1; maxLines = 3 }
        val send = {
            val payload = runCatching { NovaFlowSharePolicy.payload(tab.title, currentUrl, noteInput.text.toString()) }
            payload.onSuccess { text ->
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, tab.title.take(160).ifBlank { "Shared from Nova" })
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                runCatching { startActivity(Intent.createChooser(intent, "Nova Flow · Send to another device")) }
                    .onFailure { Toast.makeText(this, "No sharing app is available", Toast.LENGTH_SHORT).show() }
            }.onFailure { Toast.makeText(this, it.message ?: "Could not prepare the link", Toast.LENGTH_SHORT).show() }
        }
        val builder = AlertDialog.Builder(this).setTitle("Nova Flow")
            .setMessage("Send this page to another device or app using Android's sharing panel. Choose Quick Share or another trusted destination. Nova does not keep a Flow history; the link and optional note leave this device only after you choose a destination.")
            .setView(noteInput).setPositiveButton("Continue") { _, _ -> send() }.setNegativeButton("Cancel", null)
        if (tab.mode == TabMode.GUEST) {
            builder.setMessage("This sends the page link outside the Guest/Tor route. Continue only if you intend to share it. Nova does not keep a Flow history.")
        }
        builder.show()
    }

    private fun showAiImageGenerator() {
        val tab = tabManager.active() ?: return
        if (tab.mode == TabMode.GUEST || settings.read().oneVpnEnabled) {
            Toast.makeText(this, "AI image requests use a direct OpenAI connection and are disabled on Guest/Tor and 1VPN routes.", Toast.LENGTH_LONG).show()
            return
        }
        val promptInput = EditText(this).apply {
            hint = "Describe the image you want Nova to create"
            minLines = 3; maxLines = 6
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        AlertDialog.Builder(this).setTitle("Nova AI image generation")
            .setMessage("Uses your saved ChatGPT/OpenAI API key and the gpt-image-1 model. Image prompts are sent directly to OpenAI and are not saved in Nova chat history. Provider charges may apply.")
            .setView(promptInput)
            .setPositiveButton("Generate") { _, _ ->
                val prompt = promptInput.text.toString().trim().take(4_000)
                if (prompt.isBlank()) { Toast.makeText(this, "Describe the image first", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                val credentials = AiCredentialStore(this)
                val key = credentials.getKey(AiProvider.CHATGPT)
                if (key == null) { showAiKeyPrompt(AiProvider.CHATGPT); return@setPositiveButton }
                activeAiImageRequest?.cancel()
                val cancellation = AiRequestCancellation()
                activeAiImageRequest = cancellation
                status.text = "Nova · Generating image…"
                try {
                    aiImageExecutor.execute {
                        val result = runCatching { AiImageGenerator.generate(key, prompt, cancellation) }
                        key.fill('\u0000')
                        runOnUiThread {
                            if (activeAiImageRequest === cancellation) activeAiImageRequest = null
                            if (!cancellation.isCancelled && !isFinishing && !isDestroyed) {
                                result.onSuccess { bytes ->
                                    runCatching { saveGeneratedImage(bytes) }
                                        .onFailure { Toast.makeText(this, it.message ?: "Could not save the generated image", Toast.LENGTH_LONG).show() }
                                }.onFailure { Toast.makeText(this, it.message ?: "Image generation failed", Toast.LENGTH_LONG).show() }
                            }
                            status.text = "Nova · Ready"
                        }
                    }
                } catch (error: Exception) {
                    key.fill('\u0000'); activeAiImageRequest = null
                    Toast.makeText(this, error.message ?: "Could not start image generation", Toast.LENGTH_LONG).show()
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun saveGeneratedImage(bytes: ByteArray) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "Nova-${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Nova")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Android could not create the image file")
        try {
            contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: throw IllegalStateException("Android could not write the image file")
            contentResolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            Toast.makeText(this, "Image saved to Pictures/Nova", Toast.LENGTH_LONG).show()
            val viewIntent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/png")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            runCatching { startActivity(Intent.createChooser(viewIntent, "Open generated image")) }
        } catch (error: Exception) {
            contentResolver.delete(uri, null, null)
            throw error
        }
    }

    private fun showNewsFeed() {
        val tab = tabManager.active() ?: return
        if (tab.mode == TabMode.GUEST || settings.read().oneVpnEnabled) {
            Toast.makeText(this, "News feeds use a direct connection and are disabled on Guest/Tor and 1VPN routes.", Toast.LENGTH_LONG).show()
            return
        }
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)) }
        val feedSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, NewsFeedRepository.Feed.values().map { it.label })
        }
        val refresh = Button(this).apply { text = "Refresh feed"; isAllCaps = false }
        val message = TextView(this).apply { text = "News is loaded only when you open or refresh this panel. Headlines are provided by Google News RSS."; setTextColor(Color.LTGRAY); textSize = 12f }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(list) }
        panel.addView(feedSpinner); panel.addView(refresh); panel.addView(message)
        panel.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(360)))
        val dialog = AlertDialog.Builder(this).setTitle("Nova · News & sports").setView(panel).setNegativeButton("Close", null).create()
        fun loadFeed() {
            val feed = NewsFeedRepository.Feed.values().getOrElse(feedSpinner.selectedItemPosition) { NewsFeedRepository.Feed.INDIA }
            refresh.isEnabled = false; message.text = "Loading ${feed.label}…"; list.removeAllViews()
            newsExecutor.execute {
                val result = runCatching { NewsFeedRepository.fetch(feed) }
                runOnUiThread {
                    if (isFinishing || isDestroyed || !dialog.isShowing) return@runOnUiThread
                    refresh.isEnabled = true
                    result.onSuccess { stories ->
                        message.text = if (stories.isEmpty()) "No headlines were returned. Try refreshing later." else "${stories.size} headlines · Tap one to open it"
                        stories.forEach { story ->
                            val item = TextView(this).apply {
                                text = "${story.title}\n${story.source.ifBlank { "News source" }} · ${story.published}"
                                textSize = 14f; setTextColor(Color.WHITE); setPadding(dp(8), dp(12), dp(8), dp(12))
                                setOnClickListener { navigate(story.url); dialog.dismiss() }
                            }
                            list.addView(item)
                            val divider = View(this).apply { setBackgroundColor(Color.DKGRAY) }
                            list.addView(divider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
                        }
                    }.onFailure { message.text = "Could not load this feed: ${it.message ?: "network error"}" }
                }
            }
        }
        refresh.setOnClickListener { loadFeed() }
        var skipInitialFeedSelection = true
        feedSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (skipInitialFeedSelection) skipInitialFeedSelection = false else loadFeed()
            }
        }
        dialog.show()
        loadFeed()
    }
    private fun downloadCurrentPage() {
        if (tabManager.active()?.mode != TabMode.NORMAL) {
            Toast.makeText(this, "Downloads are disabled in Private and Guest tabs", Toast.LENGTH_LONG).show()
            return
        }
        if (currentUrl == NOVA_HOME_URL) {
            Toast.makeText(this, "Open a webpage before downloading", Toast.LENGTH_SHORT).show()
            return
        }
        if (settings.read().oneVpnEnabled) {
            Toast.makeText(this, "Downloads are paused while 1VPN is enabled because Android Download Manager cannot preserve the browser proxy route.", Toast.LENGTH_LONG).show()
            return
        }
        val id = downloads.enqueue(currentUrl, currentUrl)
        Toast.makeText(this, if (id == null) "This page cannot be downloaded" else "Download started", Toast.LENGTH_SHORT).show()
    }
    private fun simpleWatcher(onChange: () -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) = onChange()
    }

    private fun enterBrowserPictureInPicture() {
        if (!::browser.isInitialized || !PictureInPicturePolicy.canEnter(
                tabManager.active()?.mode, browser.isMediaPlaying()
            )) {
            val message = if (tabManager.active()?.mode != TabMode.NORMAL) {
                "Picture-in-picture is disabled in Private and Guest tabs"
            } else {
                "Start playing a video before entering picture-in-picture"
            }
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            return
        }
        val params = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
            .build()
        if (!enterPictureInPictureMode(params)) {
            Toast.makeText(this, "Picture-in-picture is unavailable on this device", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onUserLeaveHint() {
        if (!isInPictureInPictureMode && ::browser.isInitialized && PictureInPicturePolicy.canEnter(
                tabManager.active()?.mode, browser.isMediaPlaying()
            )) {
            enterBrowserPictureInPicture()
        }
        super.onUserLeaveHint()
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode && tabManager.active()?.mode != TabMode.NORMAL) {
            finish()
            return
        }
        if (::browser.isInitialized) browser.onPictureInPictureModeChanged(isInPictureInPictureMode)
        if (::browserChrome.isInitialized) {
            browserChrome.visibility = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        }
    }

    @Deprecated("Use the browser toolbar navigation controls")
    override fun onBackPressed() { if (::browser.isInitialized) browser.goBack() else super.onBackPressed() }

    @Deprecated("Required for embedded browser engine activity results")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        engines.values.forEach { it.onActivityResult(requestCode, resultCode, data) }
    }

    @Deprecated("Required for embedded browser engine runtime permissions")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        engines.values.forEach { it.onRequestPermissionsResult(requestCode, permissions, grantResults) }
    }

    private fun currentSplitPaneEngines(): List<BrowserEngine> {
        val activeId = tabManager.activeTabId
        val secondaryId = splitSecondaryTabId
        return listOfNotNull(
            activeId?.let { engines[it] },
            secondaryId?.let { engines[it] }
        ).distinct()
    }

    override fun onPause() {
        persistTabs()
        currentSplitPaneEngines().forEach { engine ->
            runCatching { engine.setActive(false) }
            runCatching { engine.onHostPause() }
        }
        super.onPause()
    }
    override fun onStop() {
        currentSplitPaneEngines().forEach { engine -> runCatching { engine.onHostStop() } }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        memoryPressure = false
        if (isolatedModeLaunched) {
            isolatedModeLaunched = false
            tabManager.activeTabId?.let { selectTab(it) }
        } else {
            val paneEngines = currentSplitPaneEngines()
            tabManager.activeTabId?.let { engines[it] }?.let { activeEngine -> browser = activeEngine }
            paneEngines.forEach { engine ->
                runCatching { engine.setActive(true) }
                runCatching { engine.onHostResume() }
            }
            tabManager.active()?.let { activeTab ->
                val activeEngine = engines[activeTab.id]
                AutofillPageContext.update(this, currentUrl, activeTab.mode,
                    allow = activeEngine != null &&
                        (activeEngine !is CefriumBrowserEngine || !activeEngine.isOfflineMode()))
            }
        }
        dispatchHomeConnectivity()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        if (::tabManager.isInitialized) {
            tabManager.active()?.let { activeTab ->
                val activeEngine = engines[activeTab.id]
                AutofillPageContext.update(this, currentUrl, activeTab.mode,
                    allow = activeEngine != null &&
                        (activeEngine !is CefriumBrowserEngine || !activeEngine.isOfflineMode()))
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::tabManager.isInitialized && splitSecondaryTabId != null) {
            renderBrowserPanes()
        }
    }
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val actualMemoryPressure = level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        if (actualMemoryPressure) {
            memoryPressure = true
            if (::tabManager.isInitialized) tabManager.activeTabId?.let { enforceLiveEngineBudget(it) }
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        memoryPressure = true
        if (::tabManager.isInitialized) tabManager.activeTabId?.let { enforceLiveEngineBudget(it) }
    }

    override fun onDestroy() {
        unregisterHomeConnectivityCallback()
        if (isFinishing) AutofillPageContext.clear(this)
        if (browserSyncReceiverRegistered) {
            runCatching { unregisterReceiver(browserSyncReceiver) }
            browserSyncReceiverRegistered = false
        }
        if (::passwordVault.isInitialized) passwordVault.lock()
        persistTabs()
        pendingFilePrompt?.let { pending ->
            pending.result.complete(pending.prompt.dismiss())
        }
        pendingFilePrompt = null
        val tabs = if (::tabManager.isInitialized) tabManager.all() else emptyList()
        val failedTabIds = mutableSetOf<String>()
        tabs.forEach { tab ->
            val engine = engines.remove(tab.id) ?: return@forEach
            runCatching { engine.setActive(false) }
            if (runCatching { engine.close() }.isFailure) {
                failedTabIds += tab.id
                EphemeralContextRegistry.retainFailedSession(engine, tab.mode)
            }
        }
        engines.values.toList().forEach { engine ->
            runCatching { engine.setActive(false) }
            if (runCatching { engine.close() }.isFailure) {
                EphemeralContextRegistry.retainFailedSession(engine, TabMode.NORMAL)
            }
        }
        engines.clear()
        activeAiRequests.values.forEach { it.cancel() }
        activeAiRequests.clear()
        tabs.filter { it.mode != TabMode.NORMAL && it.id !in failedTabIds }
            .forEach { EphemeralContextRegistry.unregisterTab(this, it.mode) }
        EphemeralContextRegistry.releaseOwner(this)
        activeAiRequests.values.forEach { it.cancel() }
        activeAiRequests.clear()
        activeAiImageRequest?.cancel()
        aiImageExecutor.shutdownNow()
        newsExecutor.shutdownNow()
        downloadExecutor.shutdown()
        agentDownloadExecutor.shutdown()
        accountExecutor.shutdown()
        aiExecutor.shutdown()
        super.onDestroy()
    }
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val NOVA_HOME_URL = "nova://home"
    }
}
