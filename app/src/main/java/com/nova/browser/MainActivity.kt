package com.nova.browser

import android.app.AlertDialog
import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import com.nova.browser.ai.AiAttachment
import com.nova.browser.ai.AiAttachmentProcessor
import com.nova.browser.ai.AiConversationGenerationRegistry
import com.nova.browser.ai.AiConversationRepository
import com.nova.browser.ai.AiRequestCancellation
import com.nova.browser.ai.showAiAssistantScreen
import com.nova.browser.data.BookmarkRepository
import com.nova.browser.data.BrowserDataRepositories
import com.nova.browser.data.BrowserSettingsRepository
import com.nova.browser.data.BrowserSyncScheduler
import com.nova.browser.data.BrowserSyncSnapshotCodec
import com.nova.browser.data.DownloadRepository
import com.nova.browser.data.NavigationHistoryRepository
import com.nova.browser.data.PasswordVaultRepository
import com.nova.browser.data.ReadingListRepository
import com.nova.browser.data.SupabaseAuthRepository
import com.nova.browser.data.SupabaseSyncRepository
import com.nova.browser.data.TabRepository
import com.nova.browser.engine.BrowserEngine
import com.nova.browser.engine.BrowserEngineBudgetController
import com.nova.browser.engine.BrowserTabManager
import com.nova.browser.engine.CefriumBrowserEngine
import com.nova.browser.engine.EphemeralContextRegistry
import com.nova.browser.engine.GeckoBrowserEngine
import com.nova.browser.engine.PictureInPicturePolicy
import com.nova.browser.engine.TabMode
import com.nova.browser.ui.CurrentValueProvider
import com.nova.browser.ui.downloads.BrowserDownloadPublisher
import com.nova.browser.ui.library.BrowserLibraryUi
import com.nova.browser.ui.library.DownloadPresentationFormatter
import com.nova.browser.ui.navigation.FindInPageInvalidationRegistry
import com.nova.browser.ui.settings.BrowserDesktopModeAction
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import org.mozilla.geckoview.WebResponse
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    internal data class PageSummaryRequest(val tabId: String, val engine: BrowserEngine, val url: String)
    internal data class PendingGeckoFilePrompt(
        val tabId: String,
        val engine: GeckoBrowserEngine,
        val prompt: FilePrompt,
        val result: GeckoResult<PromptResponse>
    )
    @Volatile internal var pendingPageSummaryRequest: PageSummaryRequest? = null
    internal var pendingBrowserSyncRefresh = false
    internal lateinit var browser: BrowserEngine
    internal lateinit var history: NavigationHistoryRepository
    internal lateinit var bookmarks: BookmarkRepository
    internal lateinit var readingList: ReadingListRepository
    internal lateinit var settings: BrowserSettingsRepository
    internal lateinit var downloads: DownloadRepository
    internal lateinit var passwordVault: PasswordVaultRepository
    internal lateinit var accountAuth: SupabaseAuthRepository
    internal lateinit var syncRepository: SupabaseSyncRepository
    internal lateinit var syncCodec: BrowserSyncSnapshotCodec
    internal lateinit var aiConversations: AiConversationRepository
    internal var vaultDialog: AlertDialog? = null
    internal lateinit var vaultAuthLauncher: ActivityResultLauncher<Intent>
    internal lateinit var tabRepository: TabRepository
    internal lateinit var tabManager: BrowserTabManager
    internal val engines = linkedMapOf<String, BrowserEngine>()
    internal val creatingEngineIds = mutableSetOf<String>()
    internal val engineObservers = mutableMapOf<String, Pair<BrowserEngine, AutoCloseable>>()
    internal val invalidatedEngineIds = mutableSetOf<String>()
    internal val pageGenerations = mutableMapOf<String, Long>()
    internal val findInPageInvalidationRegistry = FindInPageInvalidationRegistry()
    internal val activeAiRequests = java.util.concurrent.ConcurrentHashMap<String, AiRequestCancellation>()
    internal val activeBrowserAgentCancellations = java.util.concurrent.ConcurrentHashMap<String, () -> Unit>()
    internal val aiTemporaryChatTabs = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    internal lateinit var browserContainer: FrameLayout
    internal lateinit var browserChrome: LinearLayout
    internal lateinit var addressBar: LinearLayout
    internal lateinit var address: AutoCompleteTextView
    internal lateinit var suggestionsAdapter: ArrayAdapter<String>
    internal lateinit var currentAddressSuggestions: List<String>
    internal lateinit var status: TextView
    internal lateinit var tabButton: Button
    internal lateinit var compactTabStrip: android.widget.HorizontalScrollView
    internal lateinit var compactTabStripContent: LinearLayout
    internal lateinit var providerButton: Button
    internal lateinit var filePicker: ActivityResultLauncher<Array<String>>
    internal lateinit var aiAttachmentPicker: ActivityResultLauncher<Array<String>>
    internal lateinit var aiVoiceLauncher: ActivityResultLauncher<Intent>
    internal val pendingAiAttachments = mutableListOf<AiAttachment>()
    @Volatile internal var activeAiAttachmentSessionId: String? = null
    @Volatile internal var pendingAiAttachmentRequestSessionId: String? = null
    internal var activeAiComposerInput: EditText? = null
    internal var activeAiAttachmentStatus: TextView? = null
    internal lateinit var folderPicker: ActivityResultLauncher<Uri?>
    internal var pendingFilePrompt: PendingGeckoFilePrompt? = null
    internal val downloadExecutor = Executors.newSingleThreadExecutor()
    internal val agentDownloadExecutor = Executors.newSingleThreadExecutor()
    internal val accountExecutor = Executors.newSingleThreadExecutor()
    internal val aiExecutor = Executors.newSingleThreadExecutor()
    internal val aiImageExecutor = Executors.newSingleThreadExecutor()
    internal val newsExecutor = Executors.newSingleThreadExecutor()
    @Volatile internal var activeAiImageRequest: AiRequestCancellation? = null
    internal var ephemeralMemoryWarningShown = false
    internal fun aiGeneration(tabId: String): Long = AiConversationGenerationRegistry.generation(tabId)
    internal var memoryPressure = false
    internal var isolatedModeLaunched = false
    internal var desktopMode = false
    internal var activeWorkspace = "Default"
    internal var currentUrl = NOVA_HOME_URL
    internal var splitSecondaryTabId: String? = null
    internal var homeConnectivityMonitor: HomeConnectivityMonitor? = null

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
        val repositories = BrowserDataRepositories(this)
        history = repositories.history
        bookmarks = repositories.bookmarks
        readingList = repositories.readingList
        settings = repositories.settings
        downloads = repositories.downloads
        passwordVault = repositories.passwordVault
        accountAuth = repositories.accountAuth
        syncRepository = repositories.syncRepository
        syncCodec = repositories.syncCodec
        aiConversations = AiConversationRepository(this)
        BrowserSyncScheduler.ensureScheduled(this)
        tabRepository = repositories.tabRepository
        registerBrowserSyncReceiver()
        EphemeralContextRegistry.acquire(this)
        window.statusBarColor = Color.rgb(16, 16, 16)
        window.navigationBarColor = Color.BLACK
        buildBrowserUi()
        restoreOrCreateTabs()
        registerHomeConnectivityCallback()
    }

    internal fun registerHomeConnectivityCallback() {
        if (homeConnectivityMonitor != null) return
        homeConnectivityMonitor = HomeConnectivityMonitor(this, ::dispatchHomeConnectivity).also { it.start() }
    }

    internal fun dispatchHomeConnectivity() {
        if (!::tabManager.isInitialized) return
        runOnUiThread {
            val online = !NovaHomePage.isOffline(this)
            engines.forEach { (tabId, engine) ->
                if (tabManager.find(tabId)?.url == NOVA_HOME_URL) engine.updateNativeConnectivity(online)
            }
        }
    }

    internal fun unregisterHomeConnectivityCallback() {
        homeConnectivityMonitor?.stop()
        homeConnectivityMonitor = null
    }

    internal fun contextIdFor(mode: TabMode): String? = EphemeralContextRegistry.contextId(mode)

    internal var browserSyncReceiver: BrowserSyncReceiver? = null

    internal fun registerBrowserSyncReceiver() {
        if (browserSyncReceiver != null) return
        browserSyncReceiver = BrowserSyncReceiver(this, this::refreshTabsAfterBrowserSync).also { it.start() }
    }

    internal fun observeEngineState(tabId: String, engine: BrowserEngine) {
        engineObservers.remove(tabId)?.second?.close()
        val subscription = engine.observe { state ->
            runOnUiThread {
                if (!::tabManager.isInitialized) return@runOnUiThread
                if (state.isClosed) {
                    engineObservers[tabId]?.takeIf { it.first === engine }?.let { owned ->
                        engineObservers.remove(tabId)
                        owned.second.close()
                    }
                    return@runOnUiThread
                }
                if (engines[tabId] !== engine || tabManager.find(tabId) == null) return@runOnUiThread
                val observedUrl = state.url?.takeIf { it.isNotBlank() }
                val storedUrl = observedUrl?.let {
                    if (it.startsWith("data:text/html;base64,")) NOVA_HOME_URL else it
                }
                tabManager.update(tabId) { tab ->
                    tab.copy(
                        url = storedUrl ?: tab.url,
                        title = state.title.ifBlank { tab.title },
                        isLoading = state.isLoading,
                        progress = if (state.isLoading) 0 else 100,
                        engine = engine.type
                    )
                }
                if (tabManager.activeTabId == tabId) {
                    if (storedUrl != null) currentUrl = storedUrl
                    state.error?.let { failure -> status.text = "Couldn't load ${failure.url ?: currentUrl}" }
                }
            }
        }
        engineObservers[tabId] = engine to subscription
    }

    internal fun liveEngineLimit(): Int =
        BrowserEngineBudgetController.maxLiveEngines(this, memoryPressure)

    internal val desktopModeAction by lazy {
        BrowserDesktopModeAction(
            updateStoredMode = { desktopMode = it },
            applyToCurrentEngine = { browser.setDesktopMode(it) }
        )
    }

    internal val aiAttachmentProcessor by lazy {
        AiAttachmentProcessor(contentResolver) { message ->
            runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
        }
    }

    internal fun prepareAiAttachments(uris: List<Uri>): List<AiAttachment> =
        aiAttachmentProcessor.prepare(uris)

    internal fun showAiAssistant() = showAiAssistantScreen()

    internal fun showAiAssistantWithTemporaryMode(tabId: String, temporary: Boolean) {
        if (temporary) aiTemporaryChatTabs.add(tabId) else {
            aiTemporaryChatTabs.remove(tabId)
            aiConversations.clear(tabId, false)
        }
        if (tabManager.activeTabId == tabId) showAiAssistant()
    }

    internal val downloadPublisher by lazy {
        BrowserDownloadPublisher(this, downloads, downloadExecutor)
    }

    internal fun saveCefriumDownload(sourceUrl: String, title: String, sourcePath: String) =
        downloadPublisher.saveCefriumDownload(sourceUrl, title, sourcePath)

    internal fun saveExternalResponse(response: WebResponse) =
        downloadPublisher.saveExternalResponse(response)

    internal val currentTabManagerProvider by lazy { CurrentValueProvider { tabManager } }

    internal fun libraryUi() = BrowserLibraryUi(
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
        navigate = this::navigate,
        promptText = this::promptText
    )

    internal fun addCurrentBookmark() = libraryUi().addCurrentBookmark()
    internal fun showBookmarks() = libraryUi().showBookmarks()
    internal fun addCurrentToReadingList() = libraryUi().addCurrentToReadingList()
    internal fun showReadingList() = libraryUi().showReadingList()
    internal fun showHistory() = libraryUi().showHistory()
    internal fun showDownloads() = libraryUi().showDownloads()
    internal fun formatBytes(value: Long): String = DownloadPresentationFormatter.formatBytes(value)

    internal fun simpleWatcher(onChange: () -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) = onChange()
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

    internal fun currentSplitPaneEngines(): List<BrowserEngine> {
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


    internal val isAddressBarReady get() = ::addressBar.isInitialized
    internal val isBookmarksReady get() = ::bookmarks.isInitialized
    internal val isBrowserContainerReady get() = ::browserContainer.isInitialized
    internal val isCompactTabStripReady get() = ::compactTabStrip.isInitialized
    internal val isCompactTabStripContentReady get() = ::compactTabStripContent.isInitialized
    internal val isHistoryReady get() = ::history.isInitialized
    internal val isSettingsReady get() = ::settings.isInitialized
    internal val isTabButtonReady get() = ::tabButton.isInitialized
    internal val isTabRepositoryReady get() = ::tabRepository.isInitialized
    internal val isBrowserReady get() = ::browser.isInitialized
    internal val isTabManagerReady get() = ::tabManager.isInitialized
}

internal const val NOVA_HOME_URL = "nova://home"
