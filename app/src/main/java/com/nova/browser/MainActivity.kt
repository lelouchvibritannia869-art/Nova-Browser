package com.nova.browser

import com.nova.browser.ui.tabs.BrowserTabSwitcherUi
import com.nova.browser.ui.navigation.BrowserFindInPageUi
import com.nova.browser.ui.navigation.FindInPageInvalidationRegistry
import com.nova.browser.ui.settings.BrowserQuickSettingsUi
import com.nova.browser.ui.settings.BrowserDesktopModeAction
import com.nova.browser.ui.CurrentValueProvider
import com.nova.browser.ui.library.BrowserLibraryUi
import com.nova.browser.ui.library.DownloadPresentationFormatter

import android.app.AlertDialog
import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.app.DownloadManager
import android.app.KeyguardManager
import android.app.PictureInPictureParams
import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import org.mozilla.geckoview.WebResponse
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.speech.RecognizerIntent
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.content.res.Configuration
import android.util.Rational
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
import com.nova.browser.ui.downloads.BrowserDownloadPublisher
import com.nova.browser.ai.AiAttachmentProcessor
import com.nova.browser.ai.showAiAssistantScreen
import com.nova.browser.ai.AiPersistentMemoryRepository
import com.nova.browser.ai.AiProviderModelDiscovery
import com.nova.browser.ai.BrowserAgentTaskStatus
import com.nova.browser.ai.AiConversationGenerationRegistry
import com.nova.browser.ai.BrowserAgentConfirmationFormatter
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
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean


class MainActivity : ComponentActivity() {
    internal data class PageSummaryRequest(val tabId: String, val engine: BrowserEngine, val url: String)
    private data class PendingGeckoFilePrompt(
        val tabId: String,
        val engine: GeckoBrowserEngine,
        val prompt: FilePrompt,
        val result: GeckoResult<PromptResponse>
    )
    @Volatile internal var pendingPageSummaryRequest: PageSummaryRequest? = null
    private var pendingBrowserSyncRefresh = false
    internal lateinit var browser: BrowserEngine
    internal lateinit var history: NavigationHistoryRepository
    internal lateinit var bookmarks: BookmarkRepository
    private lateinit var readingList: ReadingListRepository
    internal lateinit var settings: BrowserSettingsRepository
    internal lateinit var downloads: DownloadRepository
    private lateinit var passwordVault: PasswordVaultRepository
    private lateinit var accountAuth: SupabaseAuthRepository
    private lateinit var syncRepository: SupabaseSyncRepository
    private lateinit var syncCodec: BrowserSyncSnapshotCodec
    internal lateinit var aiConversations: AiConversationRepository
    private var vaultDialog: AlertDialog? = null
    private lateinit var vaultAuthLauncher: ActivityResultLauncher<Intent>
    private lateinit var tabRepository: TabRepository
    internal lateinit var tabManager: BrowserTabManager
    internal val engines = linkedMapOf<String, BrowserEngine>()
    private val invalidatedEngineIds = mutableSetOf<String>()
    private val pageGenerations = mutableMapOf<String, Long>()
    private val findInPageInvalidationRegistry = FindInPageInvalidationRegistry()
    internal val activeAiRequests = java.util.concurrent.ConcurrentHashMap<String, AiRequestCancellation>()
    internal val activeBrowserAgentCancellations = java.util.concurrent.ConcurrentHashMap<String, () -> Unit>()
    internal val aiTemporaryChatTabs = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private lateinit var browserContainer: FrameLayout
    private lateinit var browserChrome: LinearLayout
    private lateinit var addressBar: LinearLayout
    internal lateinit var address: AutoCompleteTextView
    private lateinit var suggestionsAdapter: ArrayAdapter<String>
    private lateinit var currentAddressSuggestions: List<String>
    internal lateinit var status: TextView
    private lateinit var tabButton: Button
    private lateinit var compactTabStrip: android.widget.HorizontalScrollView
    private lateinit var compactTabStripContent: LinearLayout
    internal lateinit var providerButton: Button
    private lateinit var filePicker: ActivityResultLauncher<Array<String>>
    internal lateinit var aiAttachmentPicker: ActivityResultLauncher<Array<String>>
    internal lateinit var aiVoiceLauncher: ActivityResultLauncher<Intent>
    internal val pendingAiAttachments = mutableListOf<AiAttachment>()
    @Volatile internal var activeAiAttachmentSessionId: String? = null
    @Volatile internal var pendingAiAttachmentRequestSessionId: String? = null
    internal var activeAiComposerInput: EditText? = null
    internal var activeAiAttachmentStatus: TextView? = null
    private lateinit var folderPicker: ActivityResultLauncher<Uri?>
    private var pendingFilePrompt: PendingGeckoFilePrompt? = null
    private val downloadExecutor = Executors.newSingleThreadExecutor()
    internal val agentDownloadExecutor = Executors.newSingleThreadExecutor()
    private val accountExecutor = Executors.newSingleThreadExecutor()
    internal val aiExecutor = Executors.newSingleThreadExecutor()
    private val aiImageExecutor = Executors.newSingleThreadExecutor()
    private val newsExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var activeAiImageRequest: AiRequestCancellation? = null
    private var ephemeralMemoryWarningShown = false
    internal fun aiGeneration(tabId: String): Long = AiConversationGenerationRegistry.generation(tabId)
    private var memoryPressure = false
    private var isolatedModeLaunched = false
    internal var desktopMode = false
    internal var activeWorkspace = "Default"
    internal var currentUrl = NOVA_HOME_URL
    private var splitSecondaryTabId: String? = null
    private var homeConnectivityMonitor: HomeConnectivityMonitor? = null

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
        if (homeConnectivityMonitor != null) return
        homeConnectivityMonitor = HomeConnectivityMonitor(this, ::dispatchHomeConnectivity).also { it.start() }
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
        homeConnectivityMonitor?.stop()
        homeConnectivityMonitor = null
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

    private var browserSyncReceiver: BrowserSyncReceiver? = null

    private fun registerBrowserSyncReceiver() {
        if (browserSyncReceiver != null) return
        browserSyncReceiver = BrowserSyncReceiver(this, ::refreshTabsAfterBrowserSync).also { it.start() }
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
            if (tabManager.activeTabId == tab.id) findInPageInvalidationRegistry.invalidate()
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

    internal fun selectTab(id: String): Boolean {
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

    internal fun closeTab(id: String): Boolean {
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

    internal fun updateTabCount() {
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
    internal fun persistTabs(removedIds: Set<String> = emptySet()) {
        // The cloud snapshot is already authoritative; never merge-save stale in-memory
        // tabs while a native engine is preventing the UI from applying that snapshot.
        if (pendingBrowserSyncRefresh || !::tabRepository.isInitialized || !::tabManager.isInitialized) return
        runCatching { tabRepository.save(tabManager.all(), tabManager.activeTabId, removedIds) }
            .onFailure { error ->
                android.util.Log.e("NovaBrowser", "Could not persist the current tab snapshot", error)
                if (!isFinishing && !isDestroyed) Toast.makeText(this, "Tabs remain open, but their latest state could not be saved.", Toast.LENGTH_LONG).show()
            }
    }

    private val desktopModeAction by lazy {
        BrowserDesktopModeAction(
            updateStoredMode = { desktopMode = it },
            applyToCurrentEngine = { browser.setDesktopMode(it) }
        )
    }

    private fun showQuickSettings() {
        if (!::browser.isInitialized || !::settings.isInitialized || !::browserContainer.isInitialized) return
        BrowserQuickSettingsUi(
            context = this,
            settings = settings,
            isCefriumEngine = browser is CefriumBrowserEngine,
            tabManager = tabManager,
            desktopMode = desktopMode,
            dp = ::dp,
            actions = BrowserQuickSettingsUi.Actions(
                restartLiveSessionsForPrivacyChange = ::restartLiveSessionsForPrivacyChange,
                setDesktopMode = desktopModeAction::setEnabled,
                showFirewallSettings = ::showFirewallSettings,
                showAiAssistant = ::showAiAssistant,
                showSitePrivacySettings = ::showSitePrivacySettings,
                showDownloads = ::showDownloads,
                showBookmarks = ::showBookmarks,
                showReadingList = ::showReadingList,
                showHistory = ::showHistory,
                showSettings = ::showSettings
            )
        ).show()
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
        if (!::browser.isInitialized) return
        val engine = browser
        val tabId = tabManager.activeTabId ?: return
        BrowserFindInPageUi(
            context = this,
            engine = engine,
            tabId = tabId,
            currentPageGeneration = { pageGenerations[tabId] ?: 0L },
            isCurrentEngine = { ::browser.isInitialized && browser === engine },
            isActiveTab = { tabManager.activeTabId == tabId },
            onPageInvalidationChanged = findInPageInvalidationRegistry::register,
            clearPageInvalidation = findInPageInvalidationRegistry::clearIfCurrent,
            dp = ::dp
        ).show()
    }

    internal fun showAiKeyManager() {
        val providers = AiProvider.values()
        AlertDialog.Builder(this).setTitle("Choose AI provider")
            .setItems(providers.map { it.label }.toTypedArray()) { _, index -> showAiKeyPrompt(providers[index]) }
            .setNegativeButton("Close", null).show()
    }

    internal fun showAiKeyPrompt(provider: AiProvider) {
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

    internal val aiAttachmentProcessor by lazy {
        AiAttachmentProcessor(contentResolver) { message ->
            runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
        }
    }

    private fun prepareAiAttachments(uris: List<Uri>): List<AiAttachment> =
        aiAttachmentProcessor.prepare(uris)

    private fun showAiAssistant() = showAiAssistantScreen()

    internal fun showAiAssistantWithTemporaryMode(tabId: String, temporary: Boolean) {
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

    private val downloadPublisher by lazy {
        BrowserDownloadPublisher(this, downloads, downloadExecutor)
    }

    private fun saveCefriumDownload(sourceUrl: String, title: String, sourcePath: String) =
        downloadPublisher.saveCefriumDownload(sourceUrl, title, sourcePath)

    private fun navigateInput(input: String) {
        val raw = input.trim(); if (raw.isEmpty()) return
        val resolved = runCatching { com.nova.browser.engine.NovaCore.resolveNavigation(raw) }.getOrNull()
        if (resolved == null) { Toast.makeText(this, "This address is not supported", Toast.LENGTH_SHORT).show(); return }
        val target = if (resolved.startsWith("SEARCH:")) settings.read().searchProvider.template + URLEncoder.encode(resolved.removePrefix("SEARCH:"), "UTF-8") else resolved
        navigate(target)
    }

    internal fun navigate(url: String) {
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

    private fun saveExternalResponse(response: WebResponse) =
        downloadPublisher.saveExternalResponse(response)

    private fun updateAddressSuggestions(query: String) {
        if (!::history.isInitialized || !::bookmarks.isInitialized) return
        currentAddressSuggestions = com.nova.browser.NavigationSuggestions.suggest(
            query, history.recent(80).map { it.url } + bookmarks.all().map { it.url }, 8)
        suggestionsAdapter.clear(); suggestionsAdapter.addAll(currentAddressSuggestions); suggestionsAdapter.notifyDataSetChanged()
        if (currentAddressSuggestions.isNotEmpty() && address.hasFocus()) address.showDropDown() else address.dismissDropDown()
    }

    private val currentTabManagerProvider by lazy { CurrentValueProvider { tabManager } }

    private fun showTabs() {
        BrowserTabSwitcherUi(
            context = this,
            tabManagerProvider = currentTabManagerProvider,
            settings = settings,
            dp = ::dp,
            simpleWatcher = ::simpleWatcher,
            onSelectTab = ::selectTab,
            onCreateTab = ::createTab,
            onCloseTab = ::closeTab,
            onShowTabActions = ::showTabActions
        ).show()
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

    private fun libraryUi() = BrowserLibraryUi(
        context = this,
        bookmarks = bookmarks,
        readingList = readingList,
        history = history,
        downloads = downloads,
        settings = settings,
        tabManagerProvider = currentTabManagerProvider,
        currentUrl = { currentUrl },
        dp = ::dp,
        simpleWatcher = ::simpleWatcher,
        navigate = ::navigate,
        promptText = ::promptText
    )

    private fun addCurrentBookmark() = libraryUi().addCurrentBookmark()
    private fun showBookmarks() = libraryUi().showBookmarks()
    private fun addCurrentToReadingList() = libraryUi().addCurrentToReadingList()
    private fun showReadingList() = libraryUi().showReadingList()
    private fun showHistory() = libraryUi().showHistory()
    private fun showDownloads() = libraryUi().showDownloads()
    private fun formatBytes(value: Long): String = DownloadPresentationFormatter.formatBytes(value)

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
        browserSyncReceiver?.stop()
        browserSyncReceiver = null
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
        activeAiImageRequest?.cancel()
        aiImageExecutor.shutdownNow()
        newsExecutor.shutdownNow()
        downloadExecutor.shutdown()
        agentDownloadExecutor.shutdown()
        accountExecutor.shutdown()
        aiExecutor.shutdown()
        super.onDestroy()
    }
    internal fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

 }

internal const val NOVA_HOME_URL = "nova://home"
