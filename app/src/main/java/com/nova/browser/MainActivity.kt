package com.nova.browser

import android.app.AlertDialog
import android.app.DownloadManager
import android.app.KeyguardManager
import android.app.PictureInPictureParams
import android.content.ContentValues
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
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
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.PopupMenu
import com.nova.browser.data.Bookmark
import com.nova.browser.data.BookmarkRepository
import com.nova.browser.data.BrowserSettingsRepository
import com.nova.browser.data.BrowserSettings
import com.nova.browser.data.DownloadRecord
import com.nova.browser.data.DownloadRepository
import com.nova.browser.data.DownloadCancelResult
import com.nova.browser.data.NavigationHistoryRepository
import com.nova.browser.data.PasswordGenerator
import com.nova.browser.data.PasswordVaultRepository
import com.nova.browser.data.VaultCredential
import com.nova.browser.data.SearchProvider
import com.nova.browser.data.SupabaseAuthRepository
import com.nova.browser.data.SupabaseSyncRepository
import com.nova.browser.data.BrowserSyncSnapshotCodec
import com.nova.browser.data.RecoverableSyncCrypto
import com.nova.browser.data.TabRepository
import com.nova.browser.engine.BrowserTab
import com.nova.browser.engine.BrowserTabManager
import com.nova.browser.engine.BrowserEngine
import com.nova.browser.engine.CefriumBrowserEngine
import com.nova.browser.engine.BrowserNetworkRoute
import com.nova.browser.engine.BrowserNetworkActionPolicy
import com.nova.browser.engine.BrowserNetworkRoutingPolicy
import com.nova.browser.engine.TorProxyAvailability
import com.nova.browser.engine.EngineSelectionPolicy
import com.nova.browser.engine.EngineType
import com.nova.browser.engine.EphemeralContextRegistry
import com.nova.browser.engine.GeckoBrowserEngine
import com.nova.browser.engine.TabMode
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import org.mozilla.geckoview.WebResponse
import java.net.URI
import java.net.URLEncoder
import java.io.File
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private lateinit var browser: BrowserEngine
    private lateinit var history: NavigationHistoryRepository
    private lateinit var bookmarks: BookmarkRepository
    private lateinit var settings: BrowserSettingsRepository
    private lateinit var downloads: DownloadRepository
    private lateinit var passwordVault: PasswordVaultRepository
    private lateinit var accountAuth: SupabaseAuthRepository
    private lateinit var syncRepository: SupabaseSyncRepository
    private lateinit var syncCodec: BrowserSyncSnapshotCodec
    private var vaultDialog: AlertDialog? = null
    private lateinit var vaultAuthLauncher: ActivityResultLauncher<Intent>
    private lateinit var tabRepository: TabRepository
    private lateinit var tabManager: BrowserTabManager
    private val engines = linkedMapOf<String, BrowserEngine>()
    private lateinit var browserContainer: FrameLayout
    private lateinit var browserChrome: LinearLayout
    private lateinit var address: AutoCompleteTextView
    private lateinit var suggestionsAdapter: ArrayAdapter<String>
    private lateinit var currentAddressSuggestions: List<String>
    private lateinit var status: TextView
    private lateinit var tabButton: Button
    private lateinit var providerButton: Button
    private lateinit var filePicker: ActivityResultLauncher<Array<String>>
    private lateinit var folderPicker: ActivityResultLauncher<Uri?>
    private var pendingFilePrompt: FilePrompt? = null
    private var pendingFileResult: GeckoResult<PromptResponse>? = null
    private val downloadExecutor = Executors.newSingleThreadExecutor()
    private val torProbeExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var guestTorProbeInFlight = false
    private val accountExecutor = Executors.newSingleThreadExecutor()
    private var desktopMode = false
    private var activeWorkspace = "Default"
    private var currentUrl = NOVA_HOME_URL

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        currentAddressSuggestions = emptyList()
        filePicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { completeFilePrompt(it) }
        folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { completeFolderPrompt(it) }
        vaultAuthLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == android.app.Activity.RESULT_OK) showPasswordVaultContents()
            else passwordVault.lock()
        }
        history = NavigationHistoryRepository(this)
        bookmarks = BookmarkRepository(this)
        settings = BrowserSettingsRepository(this)
        downloads = DownloadRepository(this)
        passwordVault = PasswordVaultRepository(this)
        accountAuth = SupabaseAuthRepository(this)
        syncRepository = SupabaseSyncRepository(this)
        syncCodec = BrowserSyncSnapshotCodec(this)
        tabRepository = TabRepository(this)
        EphemeralContextRegistry.acquire(this)
        window.statusBarColor = Color.rgb(16, 16, 16)
        window.navigationBarColor = Color.BLACK
        buildBrowserUi()
        restoreOrCreateTabs()
    }

    private fun buildBrowserUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(16, 16, 16)) }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), dp(7), dp(5), dp(5))
        }
        fun action(label: String, weight: Float = 1f, click: () -> Unit): Button = Button(this).apply {
            text = label; isAllCaps = false; setTextColor(Color.WHITE); setBackgroundColor(Color.rgb(43, 43, 43))
            setOnClickListener { click() }
            toolbar.addView(this, LinearLayout.LayoutParams(0, dp(44), weight).apply { setMargins(dp(2), 0, dp(2), 0) })
        }
        action("‹") { if (::browser.isInitialized) browser.goBack() }
        action("›") { if (::browser.isInitialized) browser.goForward() }
        action("⌂") { navigate(settings.read().homePage) }
        address = AutoCompleteTextView(this).apply {
            hint = "Search or enter address"; isSingleLine = true; threshold = 2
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
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setTextColor(Color.WHITE); setHintTextColor(Color.LTGRAY); setPadding(dp(9), 0, dp(9), 0)
            setBackgroundColor(Color.rgb(42, 42, 42))
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) { navigateInput(text.toString()); true } else false
            }
        }
        toolbar.addView(address, LinearLayout.LayoutParams(0, dp(44), 4f).apply { setMargins(dp(3), 0, dp(3), 0) })
        providerButton = action(settings.read().searchProvider.label.take(3).uppercase(), 0.85f) { chooseSearchProvider() }
        action("Go") { navigateInput(address.text.toString()) }
        tabButton = action("0 tabs", 1.2f) { showTabs() }
        action("⋮") { showMenu(toolbar.getChildAt(toolbar.childCount - 1)) }
        status = TextView(this).apply { text = "Nova · Gecko engine"; setTextColor(Color.LTGRAY); textSize = 11f; setPadding(dp(12), dp(3), dp(12), dp(6)) }
        browserContainer = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        browserChrome = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(toolbar)
            addView(status)
        }
        root.addView(browserChrome)
        root.addView(browserContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun contextIdFor(mode: TabMode): String? = EphemeralContextRegistry.contextId(mode)

    private fun restoreOrCreateTabs() {
        val restored = tabRepository.restore()
        tabManager = BrowserTabManager(restored, tabRepository.restoreActiveId())
        if (tabManager.count() == 0) tabManager.create(TabMode.NORMAL, settings.read().homePage)
        val active = tabManager.activeTabId ?: tabManager.all().first().id
        selectTab(active)
    }

    private fun createEngine(tab: BrowserTab, load: Boolean): BrowserEngine {
        val browserSettings = settings.read()
        // GeckoView has no supported profile proxy API. The routing policy
        // pins VPN-enabled regular tabs and Guest/Tor to Cefrium profiles.
        val networkPlan = BrowserNetworkRoutingPolicy.select(
            tab.mode,
            browserSettings.oneVpnEnabled,
            if (tab.engineOverride) tab.engine else null
        )
        val route = networkPlan.route
        val selectedEngine = networkPlan.engine
        val engine: BrowserEngine = when (selectedEngine) {
            EngineType.CEFRIUM -> CefriumBrowserEngine(this, route)
            EngineType.GECKO -> GeckoBrowserEngine(this, privateMode = true, contextId = contextIdFor(tab.mode))
        }
        engines[tab.id] = engine
        if (engine is CefriumBrowserEngine) {
            engine.onProxyFailure = { error -> runOnUiThread {
                if (tab.id == tabManager.activeTabId) {
                    val routeName = if (route == BrowserNetworkRoute.TOR) "Tor" else "1VPN"
                    status.text = "Nova · " + routeName + " connection unavailable"
                    Toast.makeText(this, routeName + " proxy failed (network error " + error + "). Direct fallback is disabled.", Toast.LENGTH_LONG).show()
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
                    status.text = "Nova · $mode · ${formatBytes(bytes)} received · $blocked Data Saver blocked"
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
                pendingFilePrompt?.let { old -> pendingFileResult?.complete(old.dismiss()) }
                val result = GeckoResult<PromptResponse>()
                pendingFilePrompt = prompt; pendingFileResult = result
                if (prompt.type == FilePrompt.Type.FOLDER) folderPicker.launch(null)
                else filePicker.launch(prompt.mimeTypes?.takeIf { it.isNotEmpty() } ?: arrayOf("*/*"))
                result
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
            if (title.isNotBlank()) {
                tabManager.update(tab.id) { it.copy(title = title.take(240)) }
                persistTabs()
            }
        } }
        engine.onPageStarted = { url -> runOnUiThread {
            val tabState = tabManager.find(tab.id) ?: return@runOnUiThread
            val isNovaHome = url.startsWith("data:text/html;base64,")
            val storedUrl = if (isNovaHome) NOVA_HOME_URL else url
            val pageTitle = if (isNovaHome) "Nova" else url
            tabManager.update(tab.id) { it.copy(url = storedUrl, title = pageTitle, isLoading = false, progress = 100) }
            if (tab.id == tabManager.activeTabId) {
                currentUrl = storedUrl
                address.setText(if (isNovaHome) "" else url)
                val engineName = if (engine is CefriumBrowserEngine && engine.isOfflineMode()) "Offline copy" else engineLabel(engine.type)
                val routeLabel = when (route) {
                    BrowserNetworkRoute.ONE_VPN -> "1VPN"
                    BrowserNetworkRoute.TOR -> "Tor"
                    BrowserNetworkRoute.DIRECT -> engineName
                }
                status.text = "Nova · " + tab.mode.name.lowercase().replaceFirstChar { it.uppercase() } + " · " + routeLabel
            }
            if (!isNovaHome && tabState.mode == TabMode.NORMAL &&
                (url.startsWith("http://") || url.startsWith("https://"))) history.record(url, pageTitle, engine.type)
            persistTabs(); updateTabCount()
        } }
        engine.onPageError = { failed -> runOnUiThread {
            if (tab.id == tabManager.activeTabId) status.text = "Couldn't load ${failed ?: tab.url}"
            Toast.makeText(this, "Page failed to load. Check your connection or retry.", Toast.LENGTH_LONG).show()
        } }
        if (load && tab.url.isNotBlank() && tab.url != "about:home" && tab.url != NOVA_HOME_URL) engine.loadUrl(tab.url)
        return engine
    }

    private fun engineLabel(type: EngineType): String = if (type == EngineType.CEFRIUM) "Chromium" else "Gecko"

    private fun selectTab(id: String) {
        if (!tabManager.select(id)) return
        val selected = tabManager.find(id) ?: return
        val engine = engines[id] ?: createEngine(selected, load = true)
        engines.values.forEach { it.setActive(false) }
        engine.setActive(true)
        browserContainer.removeAllViews()
        browser = engine
        if (engine.view.parent is ViewGroup) (engine.view.parent as ViewGroup).removeView(engine.view)
        browserContainer.addView(engine.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val isHomeTab = selected.url == "about:home" || selected.url == NOVA_HOME_URL
        currentUrl = if (isHomeTab) NOVA_HOME_URL else selected.url
        activeWorkspace = selected.workspace
        address.setText(if (isHomeTab) "" else selected.url)
        val routeLabel = when {
            selected.mode == TabMode.GUEST -> "Tor"
            selected.mode == TabMode.NORMAL && settings.read().oneVpnEnabled -> "1VPN"
            else -> engineLabel(engine.type)
        }
        status.text = "Nova · " + selected.mode.name.lowercase().replaceFirstChar { it.uppercase() } + " · " + routeLabel
        updateTabCount(); persistTabs(); enforceLiveEngineBudget(id)
        if (isHomeTab) navigate(settings.read().homePage)
    }

    private fun createTab(mode: TabMode = TabMode.NORMAL, url: String = settings.read().homePage) {
        if (mode != TabMode.GUEST) {
            createTabAfterTorCheck(mode, url)
            return
        }
        if (guestTorProbeInFlight) {
            Toast.makeText(this, "Checking Tor connection…", Toast.LENGTH_SHORT).show()
            return
        }
        guestTorProbeInFlight = true
        torProbeExecutor.execute {
            val ready = TorProxyAvailability.isReady(applicationContext)
            runOnUiThread {
                guestTorProbeInFlight = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (ready) createTabAfterTorCheck(mode, url) else showTorNotReadyDialog()
            }
        }
    }

    private fun showTorNotReadyDialog() {
        val launchOrbot = packageManager.getLaunchIntentForPackage(TorProxyAvailability.ORBOT_PACKAGE)
        AlertDialog.Builder(this)
            .setTitle("Tor is not connected")
            .setMessage(if (launchOrbot != null) {
                "Guest mode is Tor-only. Start the official Orbot app, wait until it is Connected, then open Guest mode again. Nova also verifies the Tor exit before opening the Guest session."
            } else {
                "Guest mode is Tor-only and requires the official Orbot app. Install Orbot, connect it, then open Guest mode again."
            })
            .setPositiveButton(if (launchOrbot != null) "Open Orbot" else "Install Orbot") { _, _ ->
                if (launchOrbot != null) {
                    runCatching { startActivity(launchOrbot) }
                } else {
                    val storeIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + TorProxyAvailability.ORBOT_PACKAGE))
                    runCatching { startActivity(storeIntent) }.onFailure {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=" + TorProxyAvailability.ORBOT_PACKAGE)))
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun createTabAfterTorCheck(mode: TabMode, url: String) {
        if (!tabManager.canCreate(mode)) {
            Toast.makeText(this, "You can keep up to ${BrowserTabManager.MAX_NORMAL_TABS} normal tabs. Close one before creating another.", Toast.LENGTH_LONG).show()
            return
        }
        if (!EphemeralContextRegistry.registerTab(mode)) {
            Toast.makeText(this, "The previous ${mode.name.lowercase()} session is still closing. Try again after Nova retries cleanup.", Toast.LENGTH_LONG).show()
            return
        }
        val tab = tabManager.create(mode, url)
        tabManager.setWorkspace(tab.id, activeWorkspace)
        selectTab(tab.id)
    }

    /** Keep at most two live engines, but never evict the last Guest engine while Guest tabs remain. */
    private fun enforceLiveEngineBudget(activeId: String) {
        while (engines.size > MAX_LIVE_ENGINES) {
            val keepGuestEngineId = engines.keys
                .filter { tabManager.find(it)?.mode == TabMode.GUEST }
                .maxByOrNull { id -> tabManager.find(id)?.lastAccessedAt ?: Long.MIN_VALUE }
            val candidate = engines.keys.filter { it != activeId && it != keepGuestEngineId }
                .minByOrNull { id -> tabManager.find(id)?.lastAccessedAt ?: Long.MIN_VALUE } ?: break
            val old = engines[candidate] ?: continue
            runCatching { old.setActive(false) }
            if (runCatching { old.close() }.isSuccess) { if (engines[candidate] === old) engines.remove(candidate) }
            else {
                Toast.makeText(this, "Nova kept this tab's engine alive because it did not close cleanly", Toast.LENGTH_LONG).show()
                break
            }
        }
    }

    private fun closeTab(id: String) {
        val closingMode = tabManager.find(id)?.mode ?: TabMode.NORMAL
        val nextGuest = if (closingMode == TabMode.GUEST) {
            tabManager.all().filter { it.id != id && it.mode == TabMode.GUEST }.maxByOrNull { it.lastAccessedAt }
        } else null
        val hasOtherLiveGuestEngine = engines.keys.any { it != id && tabManager.find(it)?.mode == TabMode.GUEST }
        val guestKeeper = if (nextGuest != null && !hasOtherLiveGuestEngine) {
            runCatching { createEngine(nextGuest, load = true) }.getOrElse {
                Toast.makeText(this, "Nova could not preserve the Guest session safely. The tab was kept open.", Toast.LENGTH_LONG).show()
                return
            }
        } else null
        val engine = engines[id]
        if (engine != null) {
            val wasActive = tabManager.activeTabId == id
            runCatching { engine.setActive(false) }
            if (runCatching { engine.close() }.isFailure) {
                guestKeeper?.let { keeper ->
                    if (runCatching { keeper.close() }.isSuccess) {
                        nextGuest?.id?.let { keeperTabId -> if (engines[keeperTabId] === keeper) engines.remove(keeperTabId) }
                    }
                }
                runCatching { engine.setActive(wasActive) }
                Toast.makeText(this, "The browser engine could not close safely. The tab was kept; try closing it again.", Toast.LENGTH_LONG).show()
                return
            }
            if (engines[id] === engine) engines.remove(id)
        }
        val next = tabManager.close(id)
        EphemeralContextRegistry.unregisterTab(this, closingMode)
        if (next == null) {
            val fresh = tabManager.create(TabMode.NORMAL, settings.read().homePage)
            selectTab(fresh.id)
        } else selectTab(next.id)
        persistTabs(); updateTabCount()
    }

    private fun updateTabCount() { if (::tabButton.isInitialized && ::tabManager.isInitialized) tabButton.text = "${tabManager.count()} tabs" }
    private fun persistTabs() { if (::tabRepository.isInitialized && ::tabManager.isInitialized) tabRepository.save(tabManager.all(), tabManager.activeTabId) }

    private fun showMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add("New tab").setOnMenuItemClickListener { createTab(); true }
            menu.add("New private tab").setOnMenuItemClickListener { createTab(TabMode.PRIVATE); true }
            menu.add("New guest tab").setOnMenuItemClickListener { createTab(TabMode.GUEST); true }
            menu.add("All tabs / groups").setOnMenuItemClickListener { showTabs(); true }
            menu.add("Bookmarks").setOnMenuItemClickListener { showBookmarks(); true }
            menu.add("History").setOnMenuItemClickListener { showHistory(); true }
            menu.add("Downloads").setOnMenuItemClickListener { showDownloads(); true }
            menu.add("Password vault").setOnMenuItemClickListener { openPasswordVault(); true }
            menu.add("Nova account").setOnMenuItemClickListener { showNovaAccount(); true }
            menu.add("Add bookmark").setOnMenuItemClickListener { addCurrentBookmark(); true }
            menu.add("Group current tab").setOnMenuItemClickListener { promptGroupCurrent(); true }
            menu.add("Move to workspace").setOnMenuItemClickListener { promptWorkspaceCurrent(); true }
            menu.add("Search engine").setOnMenuItemClickListener { chooseSearchProvider(); true }
            menu.add("Homepage and settings").setOnMenuItemClickListener { showSettings(); true }
            menu.add(if (desktopMode) "Mobile site" else "Desktop site").setOnMenuItemClickListener {
                desktopMode = !desktopMode; browser.setDesktopMode(desktopMode)
                Toast.makeText(this@MainActivity, if (desktopMode) "Desktop site enabled" else "Mobile site enabled", Toast.LENGTH_SHORT).show(); true
            }
            menu.add("Share page").setOnMenuItemClickListener { shareCurrentPage(); true }
            menu.add("Download current page").apply {
                val activeMode = tabManager.active()?.mode ?: TabMode.NORMAL
                isEnabled = BrowserNetworkActionPolicy.canUseAndroidDownload(activeMode, settings.read().oneVpnEnabled)
                setOnMenuItemClickListener { downloadCurrentPage(); true }
            }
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
            menu.add("Exit offline copy").apply {
                isVisible = (browser as? CefriumBrowserEngine)?.isOfflineMode() == true
                setOnMenuItemClickListener {
                    val engine = browser as? CefriumBrowserEngine
                    if (engine?.exitOfflineMode() == true) status.text = "Nova · Normal · Cefrium · Online"
                    true
                }
            }
            menu.add("Open current page in Gecko (GET only)").apply {
                val activeMode = tabManager.active()?.mode ?: TabMode.NORMAL
                isEnabled = BrowserNetworkActionPolicy.canHandoffToGecko(activeMode, settings.read().oneVpnEnabled) &&
                    browser.canSafelyHandoffCurrentPage() && browser.type == EngineType.CEFRIUM &&
                    (browser as? CefriumBrowserEngine)?.isOfflineMode() != true
                setOnMenuItemClickListener { handoffCurrentPageToGecko(); true }
            }
            menu.add("Picture in picture").setOnMenuItemClickListener { enterBrowserPictureInPicture(); true }
            menu.add("Reload").setOnMenuItemClickListener { browser.reload(); true }
            show()
        }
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
        val engine = browser as? CefriumBrowserEngine ?: return
        val records = engine.offlinePageList()
        if (records.isEmpty()) {
            Toast.makeText(this, "No offline pages saved on this device", Toast.LENGTH_SHORT).show()
            return
        }
        val list = ListView(this)
        val labels = records.map { record ->
            val completeness = if (record.hasNoKnownGaps) "No detected capture gaps" else "Partial capture"
            "${record.title}\n$completeness · ${record.resourceCount} resources · ${formatBytes(record.byteCount)}\n${record.originalUrl}"
        }
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
        list.adapter = adapter
        val dialog = AlertDialog.Builder(this).setTitle("Offline pages").setView(list)
            .setPositiveButton("Done", null).create()
        list.setOnItemClickListener { _, _, position, _ ->
            val selected = records[position]
            if (engine.openOfflineSnapshot(selected.id)) {
                currentUrl = selected.originalUrl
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

    private fun handoffCurrentPageToGecko() {
        val active = tabManager.active() ?: return
        if (!BrowserNetworkActionPolicy.canHandoffToGecko(active.mode, settings.read().oneVpnEnabled) ||
            browser.type != EngineType.CEFRIUM || !browser.canSafelyHandoffCurrentPage()) {
            val message = if (settings.read().oneVpnEnabled) "Engine handoff is disabled while 1VPN is enabled so navigation cannot bypass the browser proxy." else "This page cannot be safely handed off. Only GET navigation is supported."
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            return
        }
        val url = currentUrl
        val valid = runCatching { URI(url).let { it.scheme in setOf("http", "https") && !it.host.isNullOrBlank() } }.getOrDefault(false)
        if (!valid) return
        engines.remove(active.id)?.let { old -> old.setActive(false); old.close() }
        tabManager.update(active.id) { it.copy(url = url, engine = EngineType.GECKO, engineOverride = true, isLoading = true, progress = 0) }
        persistTabs()
        selectTab(active.id)
        Toast.makeText(this, "Opened in Gecko. No POST data or form state was transferred.", Toast.LENGTH_LONG).show()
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
        val engineUrl = if (isNovaHome) NovaHomePage.dataUri(settings.read().searchProvider) else requested
        val storedUrl = if (isNovaHome) NOVA_HOME_URL else requested
        currentUrl = storedUrl
        address.setText(if (isNovaHome) "" else requested)
        val load = runCatching { browser.loadUrl(engineUrl) }
        if (load.isFailure) { status.text = "Page could not be opened"; Toast.makeText(this, "Could not open this page", Toast.LENGTH_SHORT).show(); return }
        tabManager.update(active.id) { it.copy(url = storedUrl, title = if (isNovaHome) "Nova" else requested, isLoading = true, progress = 0) }
        persistTabs(); status.text = "Nova · ${if (isNovaHome) "Home" else "Loading"} · ${engineLabel(browser.type)}"
    }

    private fun completeFilePrompt(uris: List<Uri>) {
        val prompt = pendingFilePrompt; val result = pendingFileResult
        if (prompt != null && result != null) {
            val response = if (uris.isEmpty()) prompt.dismiss() else if (prompt.type == FilePrompt.Type.SINGLE) prompt.confirm(this, uris.first()) else prompt.confirm(this, uris.toTypedArray())
            result.complete(response)
        }
        pendingFilePrompt = null; pendingFileResult = null
    }
    private fun completeFolderPrompt(uri: Uri?) {
        val prompt = pendingFilePrompt; val result = pendingFileResult
        if (prompt != null && result != null) result.complete(if (uri == null) prompt.dismiss() else prompt.confirm(this, uri))
        pendingFilePrompt = null; pendingFileResult = null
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
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(4)) }
        val workspacePicker = Spinner(this)
        val list = ListView(this)
        val workspaces = listOf("All workspaces") + tabManager.all().map { it.workspace }.distinct().sorted()
        workspacePicker.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, workspaces)
        box.addView(workspacePicker)
        box.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(380)))
        var rows = tabManager.all()
        fun refresh() {
            val filter = workspacePicker.selectedItem?.toString() ?: "All workspaces"
            rows = tabManager.all().filter { filter == "All workspaces" || it.workspace == filter }
            val labels = rows.map { tab ->
                val mode = if (tab.mode == TabMode.NORMAL) "Normal" else tab.mode.name.lowercase().replaceFirstChar { it.uppercase() }
                val group = tab.groupName?.let { " · Group: $it" }.orEmpty()
                "[$mode] ${tab.title}\n${tab.workspace}$group · ${tab.url}"
            }
            list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_2, android.R.id.text1, labels)
        }
        workspacePicker.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = refresh()
        }
        list.setOnItemClickListener { _, _, position, _ -> selectTab(rows[position].id) }
        list.setOnItemLongClickListener { _, _, position, _ -> showTabActions(rows[position]); true }
        AlertDialog.Builder(this).setTitle("Tabs · ${tabManager.count()}").setView(box)
            .setPositiveButton("+ New tab") { _, _ -> createTab() }
            .setNeutralButton("Private tab") { _, _ -> createTab(TabMode.PRIVATE) }
            .setNegativeButton("Close", null).show()
        refresh()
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
            val saved = bookmarks.add(currentUrl, title.text.toString(), folder.text.toString())
            Toast.makeText(this, if (saved == null) "Only HTTP(S) pages can be bookmarked" else "Bookmark saved", Toast.LENGTH_SHORT).show()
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
            1 -> promptText("Bookmark title", bookmark.title) { bookmarks.updateTitle(bookmark.id, it) }
            2 -> promptText("Folder name", bookmark.folder) { bookmarks.moveToFolder(bookmark.id, it) }
            3 -> AlertDialog.Builder(this).setMessage("Delete this bookmark?").setPositiveButton("Delete") { _, _ -> bookmarks.remove(bookmark.id) }
                .setNegativeButton("Cancel", null).show()
        } }.show()
    }

    private fun showHistory() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(4)) }
        val search = EditText(this).apply { hint = "Search history" }
        val list = ListView(this); box.addView(search); box.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(380)))
        var rows = emptyList<com.nova.browser.engine.NavigationRecord>()
        fun refresh() {
            rows = history.search(search.text.toString(), 500)
            list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_2, android.R.id.text1,
                rows.map { "${it.title}\n${it.url} · ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it.visitedAt))}" })
        }
        search.addTextChangedListener(simpleWatcher { refresh() })
        list.setOnItemClickListener { _, _, position, _ -> navigate(rows[position].url) }
        list.setOnItemLongClickListener { _, _, position, _ ->
            val item = rows[position]
            AlertDialog.Builder(this).setItems(arrayOf("Open", "Remove from history")) { _, which ->
                if (which == 0) navigate(item.url) else { history.remove(item.url); refresh() }
            }.show(); true
        }
        AlertDialog.Builder(this).setTitle("History").setView(box).setPositiveButton("Done", null)
            .setNeutralButton("Clear history") { _, _ ->
                AlertDialog.Builder(this).setMessage("Clear all normal browsing history?")
                    .setPositiveButton("Clear") { _, _ -> history.clear(); refresh() }.setNegativeButton("Cancel", null).show()
            }.show()
        refresh()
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
    private fun formatBytes(value: Long): String = if (value < 1024L * 1024L * 1024L) {
        "%.2f MB".format(value / (1024.0 * 1024.0))
    } else {
        "%.2f GB".format(value / (1024.0 * 1024.0 * 1024.0))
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
        val currentOrigin = runCatching {
            URI(currentUrl).let { if (it.scheme in listOf("http", "https") && !it.host.isNullOrBlank()) "${it.scheme}://${it.host}" else "" }
        }.getOrDefault("")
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
                                runOnUiThread { Toast.makeText(this, if (signedOut.isSuccess) "Signed out" else "Local session cleared", Toast.LENGTH_SHORT).show() }
                            }
                        }.setNeutralButton("Close", null).show()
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
        val input = EditText(this).apply {
            hint = "Recovery passphrase (12+ characters)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        AlertDialog.Builder(this).setTitle("Encrypt Nova sync")
            .setMessage("Create a strong passphrase on your first sync. Enter the same passphrase on other devices. Nova does not upload the passphrase or plaintext data. Keep it safe: it cannot be recovered if lost.")
            .setView(input)
            .setPositiveButton("Continue") { _, _ ->
                val passphrase = CharArray(input.text.length) { index -> input.text[index] }
                input.text.clear()
                if (passphrase.size < 12) {
                    passphrase.fill('\u0000')
                    Toast.makeText(this, "Use at least 12 characters", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                accountExecutor.execute {
                    val result = runCatching {
                        val localBrowser = syncCodec.exportBrowserSnapshot()
                        val localVault = syncCodec.exportVaultSnapshot()
                        val encryptedLocal = RecoverableSyncCrypto.encrypt(localBrowser, localVault, passphrase)
                        val remote = syncRepository.download()
                        val remotePlain = remote?.let { RecoverableSyncCrypto.decrypt(it.bundle, passphrase) }
                        Triple(encryptedLocal, remote, remotePlain)
                    }
                    passphrase.fill('\u0000')
                    runOnUiThread {
                        result.onSuccess { (localBundle, remote, remotePlain) ->
                            if (remote == null) {
                                accountExecutor.execute {
                                    val uploaded = runCatching { syncRepository.upload(localBundle, null) }
                                    runOnUiThread { Toast.makeText(this, if (uploaded.isSuccess) "Encrypted Nova backup uploaded" else uploaded.exceptionOrNull()?.message ?: "Sync upload failed", Toast.LENGTH_LONG).show() }
                                }
                            } else {
                                showNovaSyncConflict(localBundle, remote.updatedAt, remotePlain!!.first, remotePlain.second)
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
        remoteVault: String
    ) {
        AlertDialog.Builder(this).setTitle("Cloud backup already exists")
            .setMessage("Choose which copy to keep. Upload replaces the cloud snapshot with this phone. Restore replaces this phone's bookmarks, history, settings, normal tabs and password vault with the cloud copy. No automatic merge is attempted.")
            .setPositiveButton("Upload this phone") { _, _ ->
                accountExecutor.execute {
                    val result = runCatching { syncRepository.upload(localBundle, remoteUpdatedAt) }
                    runOnUiThread { Toast.makeText(this, if (result.isSuccess) "Encrypted Nova backup updated" else result.exceptionOrNull()?.message ?: "Sync conflict; download again", Toast.LENGTH_LONG).show() }
                }
            }
            .setNegativeButton("Restore cloud copy") { _, _ ->
                runCatching {
                    syncCodec.validateBrowserSnapshot(remoteBrowser)
                    syncCodec.validateVaultSnapshot(remoteVault)
                    syncCodec.importBrowserSnapshot(remoteBrowser)
                    syncCodec.importVaultSnapshot(remoteVault)
                }.onSuccess {
                    Toast.makeText(this, "Cloud data restored", Toast.LENGTH_LONG).show()
                    recreate()
                }.onFailure { error ->
                    Toast.makeText(this, error.message ?: "Could not restore cloud data", Toast.LENGTH_LONG).show()
                }
            }.setNeutralButton("Cancel", null).show()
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

    private fun showSettings() {
        val current = settings.read()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val home = EditText(this).apply { hint = "Homepage URL"; setText(current.homePage) }
        val dataSaver = CheckBox(this).apply {
            text = "Data Saver: block images, video/audio and prefetches in Cefrium normal tabs"
            setTextColor(Color.WHITE)
            isChecked = current.dataSaver
        }
        val oneVpn = CheckBox(this).apply {
            text = "Use 1VPN for regular browsing (Cefrium tabs)"
            setTextColor(Color.WHITE)
            isChecked = current.oneVpnEnabled
        }
        val trackingProtection = CheckBox(this).apply {
            text = "Block ads and trackers (GeckoView + Cefrium EasyList)"
            setTextColor(Color.WHITE)
            isChecked = current.trackingProtection
        }
        val globalPrivacyControl = CheckBox(this).apply {
            text = "Expose Global Privacy Control signal to websites"
            setTextColor(Color.WHITE)
            isChecked = current.globalPrivacyControl
        }
        val fingerprintingProtection = CheckBox(this).apply {
            text = "Reduce common fingerprinting signals (best effort)"
            setTextColor(Color.WHITE)
            isChecked = current.fingerprintingProtection
        }
        val secureDns = CheckBox(this).apply {
            text = "Use secure DNS (DNS-over-HTTPS)"
            setTextColor(Color.WHITE)
            isChecked = current.secureDnsEnabled
        }
        val resolver = EditText(this).apply {
            hint = "HTTPS DNS resolver URL (used in strict mode)"
            setText(current.secureDnsUrl)
            setSingleLine(true)
        }
        val strictDns = CheckBox(this).apply {
            text = "Strict custom DNS (no system fallback)"
            setTextColor(Color.WHITE)
            isChecked = current.secureDnsStrict
        }
        val privacyNote = TextView(this).apply {
            text = "1VPN routes regular tabs through its HTTPS proxy; it does not route Nova account sync or other app services. When enabled, regular tabs use Cefrium so the proxy is applied before navigation. Private tabs remain separate and are not routed by this setting. Guest mode is Tor-only and uses Orbot's local SOCKS5 connection through an isolated, in-memory Cefrium profile; Guest mode will not open until Orbot is connected. Both proxy routes fail closed, and WebRTC UDP that bypasses the proxy is disabled. Tracker blocking uses GeckoView native protection and Cefrium EasyList/YouTube filters. DNS automatic mode allows system fallback; strict mode uses the custom HTTPS resolver."
            setTextColor(Color.LTGRAY)
            textSize = 12f
            setPadding(0, dp(2), 0, dp(8))
        }
        box.addView(TextView(this).apply { text = "Homepage (use nova://home for Nova start page)"; setTextColor(Color.WHITE) })
        box.addView(home)
        box.addView(dataSaver)
        box.addView(oneVpn)
        box.addView(trackingProtection)
        box.addView(globalPrivacyControl)
        box.addView(fingerprintingProtection)
        box.addView(secureDns)
        box.addView(strictDns)
        box.addView(resolver)
        box.addView(privacyNote)
        AlertDialog.Builder(this).setTitle("Nova settings").setView(box).setPositiveButton("Save") { _, _ ->
            val value = home.text.toString().trim()
            val valid = value == NOVA_HOME_URL || runCatching { URI(value).let { it.scheme in listOf("http", "https") && !it.host.isNullOrBlank() } }.getOrDefault(false)
            if (!valid) Toast.makeText(this, "Homepage must be nova://home or a valid HTTP(S) address", Toast.LENGTH_LONG).show()
            else {
                val dnsUrl = resolver.text.toString().trim()
                val validDns = runCatching {
                    URI(dnsUrl).let { it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null }
                }.getOrDefault(false)
                if (!validDns) {
                    Toast.makeText(this, "Secure DNS requires a valid HTTPS resolver URL", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val next = settings.update { it.copy(homePage = value,
                    dataSaver = dataSaver.isChecked,
                    oneVpnEnabled = oneVpn.isChecked,
                    trackingProtection = trackingProtection.isChecked,
                    globalPrivacyControl = globalPrivacyControl.isChecked,
                    fingerprintingProtection = fingerprintingProtection.isChecked,
                    secureDnsEnabled = secureDns.isChecked, secureDnsUrl = dnsUrl,
                    secureDnsStrict = strictDns.isChecked) }
                val privacyChanged = current.dataSaver != next.dataSaver ||
                    current.trackingProtection != next.trackingProtection ||
                    current.globalPrivacyControl != next.globalPrivacyControl ||
                    current.fingerprintingProtection != next.fingerprintingProtection ||
                    current.secureDnsEnabled != next.secureDnsEnabled || current.secureDnsUrl != next.secureDnsUrl ||
                    current.secureDnsStrict != next.secureDnsStrict ||
                    current.oneVpnEnabled != next.oneVpnEnabled
                if (privacyChanged) {
                    if (!restartLiveSessionsForPrivacyChange(current)) return@setPositiveButton
                } else if (currentUrl == NOVA_HOME_URL) navigate(value)
                val savedMessage = when {
                    current.dataSaver != next.dataSaver && next.dataSaver -> "Data Saver enabled for Cefrium normal tabs"
                    current.dataSaver != next.dataSaver -> "Data Saver disabled"
                    current.oneVpnEnabled != next.oneVpnEnabled -> if (next.oneVpnEnabled) "1VPN enabled for regular tabs" else "1VPN disabled"
                    current.secureDnsEnabled != next.secureDnsEnabled -> if (next.secureDnsEnabled) "Secure DNS enabled" else "Secure DNS disabled"
                    else -> "Settings saved"
                }
                val guestSessionsOpen = tabManager.all().any { it.mode == TabMode.GUEST }
                val finalMessage = if (privacyChanged && guestSessionsOpen) "$savedMessage. Existing Guest sessions keep their current in-memory privacy settings until closed." else savedMessage
                Toast.makeText(this, finalMessage, if (guestSessionsOpen && privacyChanged) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
            }
        }.setNegativeButton("Cancel", null).show()
    }

    private fun restartLiveSessionsForPrivacyChange(previousSettings: BrowserSettings): Boolean {
        val activeId = tabManager.activeTabId ?: return true
        val failed = mutableListOf<String>()
        engines.entries.toList().forEach { (id, engine) ->
            if (tabManager.find(id)?.mode == TabMode.GUEST) return@forEach
            runCatching { engine.setActive(false) }
            if (runCatching { engine.close() }.isSuccess) {
                if (engines[id] === engine) engines.remove(id)
            } else {
                failed += id
                if (id == activeId) runCatching { engine.setActive(true) }
            }
        }
        if (failed.isNotEmpty()) {
            settings.update { previousSettings }
            browserContainer.removeAllViews()
            selectTab(activeId)
            Toast.makeText(this, "Settings were rolled back because an engine could not close safely. Existing Guest sessions were kept in memory.", Toast.LENGTH_LONG).show()
            return false
        }
        browserContainer.removeAllViews()
        selectTab(activeId)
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
        val share = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, currentUrl) }
        runCatching { startActivity(Intent.createChooser(share, "Share page")) }
            .onFailure { Toast.makeText(this, "No app is available to share this page", Toast.LENGTH_SHORT).show() }
    }
    private fun downloadCurrentPage() {
        val activeMode = tabManager.active()?.mode ?: TabMode.NORMAL
        if (!BrowserNetworkActionPolicy.canUseAndroidDownload(activeMode, settings.read().oneVpnEnabled)) {
            val message = when {
                activeMode != TabMode.NORMAL -> "Downloads are disabled in Private and Guest tabs"
                settings.read().oneVpnEnabled -> "This Android download path bypasses the 1VPN browser proxy. Use the page's Cefrium download action or turn 1VPN off."
                else -> "Downloads are unavailable in this tab"
            }
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            return
        }
        if (currentUrl == NOVA_HOME_URL) {
            Toast.makeText(this, "Open a webpage before downloading", Toast.LENGTH_SHORT).show()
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
        if (!::browser.isInitialized || !browser.isMediaPlaying()) {
            Toast.makeText(this, "Start playing a video before entering picture-in-picture", Toast.LENGTH_SHORT).show()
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
        if (!isInPictureInPictureMode && ::browser.isInitialized && browser.isMediaPlaying()) {
            enterBrowserPictureInPicture()
        }
        super.onUserLeaveHint()
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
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

    override fun onPause() {
        persistTabs()
        if (::browser.isInitialized) {
            browser.setActive(false)
            browser.onHostPause()
        }
        super.onPause()
    }
    override fun onResume() {
        super.onResume()
        if (::browser.isInitialized) {
            browser.setActive(true)
            browser.onHostResume()
        }
    }
    override fun onDestroy() {
        if (::passwordVault.isInitialized) passwordVault.lock()
        persistTabs()
        pendingFilePrompt?.let { prompt -> pendingFileResult?.complete(prompt.dismiss()) }
        pendingFilePrompt = null; pendingFileResult = null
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
        tabs.filter { it.mode != TabMode.NORMAL && it.id !in failedTabIds }
            .forEach { EphemeralContextRegistry.unregisterTab(this, it.mode) }
        EphemeralContextRegistry.releaseOwner(this)
        downloadExecutor.shutdown()
        accountExecutor.shutdown()
        torProbeExecutor.shutdownNow()
        super.onDestroy()
    }
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val MAX_LIVE_ENGINES = 2
        const val NOVA_HOME_URL = "nova://home"
    }
}
