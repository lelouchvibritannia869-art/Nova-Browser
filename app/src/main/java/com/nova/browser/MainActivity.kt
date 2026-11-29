package com.nova.browser

import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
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
import com.nova.browser.data.DownloadRecord
import com.nova.browser.data.DownloadRepository
import com.nova.browser.data.NavigationHistoryRepository
import com.nova.browser.data.SearchProvider
import com.nova.browser.data.TabRepository
import com.nova.browser.engine.BrowserTab
import com.nova.browser.engine.BrowserTabManager
import com.nova.browser.engine.EngineType
import com.nova.browser.engine.GeckoBrowserEngine
import com.nova.browser.engine.TabMode
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import org.mozilla.geckoview.WebResponse
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.UUID

class MainActivity : ComponentActivity() {
    private lateinit var browser: GeckoBrowserEngine
    private lateinit var history: NavigationHistoryRepository
    private lateinit var bookmarks: BookmarkRepository
    private lateinit var settings: BrowserSettingsRepository
    private lateinit var downloads: DownloadRepository
    private lateinit var tabRepository: TabRepository
    private lateinit var tabManager: BrowserTabManager
    private val engines = linkedMapOf<String, GeckoBrowserEngine>()
    private lateinit var browserContainer: FrameLayout
    private lateinit var address: AutoCompleteTextView
    private lateinit var suggestionsAdapter: ArrayAdapter<String>
    private lateinit var currentAddressSuggestions: List<String>
    private lateinit var status: TextView
    private lateinit var tabButton: Button
    private lateinit var filePicker: ActivityResultLauncher<Array<String>>
    private lateinit var folderPicker: ActivityResultLauncher<Uri?>
    private var pendingFilePrompt: FilePrompt? = null
    private var pendingFileResult: GeckoResult<PromptResponse>? = null
    private val downloadExecutor = Executors.newSingleThreadExecutor()
    private var desktopMode = false
    private var activeWorkspace = "Default"
    private lateinit var privateContextId: String
    private lateinit var guestContextId: String
    private var currentUrl = "https://www.google.com"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        currentAddressSuggestions = emptyList()
        filePicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { completeFilePrompt(it) }
        folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { completeFolderPrompt(it) }
        history = NavigationHistoryRepository(this)
        bookmarks = BookmarkRepository(this)
        settings = BrowserSettingsRepository(this)
        downloads = DownloadRepository(this)
        tabRepository = TabRepository(this)
        prepareEphemeralContexts()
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
        action("Go") { navigateInput(address.text.toString()) }
        tabButton = action("0 tabs", 1.2f) { showTabs() }
        action("⋮") { showMenu(toolbar.getChildAt(toolbar.childCount - 1)) }
        status = TextView(this).apply { text = "Nova · Gecko engine"; setTextColor(Color.LTGRAY); textSize = 11f; setPadding(dp(12), dp(3), dp(12), dp(6)) }
        browserContainer = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        root.addView(toolbar); root.addView(status)
        root.addView(browserContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun ephemeralContextPrefs() = getSharedPreferences("nova_ephemeral_contexts", MODE_PRIVATE)

    /** Old IDs survive abrupt process death only so their storage can be purged on next launch. */
    private fun prepareEphemeralContexts() {
        val prefs = ephemeralContextPrefs()
        val runtime = GeckoRuntime.getDefault(applicationContext)
        prefs.getStringSet(KEY_CONTEXT_IDS, emptySet()).orEmpty().toList().forEach { stale ->
            runCatching { runtime.getStorageController().clearDataForSessionContext(stale) }
        }
        privateContextId = newContextId("private")
        guestContextId = newContextId("guest")
        persistEphemeralContextIds()
    }

    private fun newContextId(mode: String) = "nova-$mode-${UUID.randomUUID()}"

    private fun contextIdFor(mode: TabMode): String? = when (mode) {
        TabMode.NORMAL -> null
        TabMode.PRIVATE -> privateContextId
        TabMode.GUEST -> guestContextId
    }

    private fun persistEphemeralContextIds() {
        ephemeralContextPrefs().edit().putStringSet(KEY_CONTEXT_IDS, setOf(privateContextId, guestContextId)).commit()
    }

    private fun clearModeContextIfUnused(mode: TabMode) {
        if (mode == TabMode.NORMAL || tabManager.all().any { it.mode == mode }) return
        val oldId = contextIdFor(mode) ?: return
        runCatching { GeckoRuntime.getDefault(applicationContext).getStorageController().clearDataForSessionContext(oldId) }
        if (mode == TabMode.PRIVATE) privateContextId = newContextId("private")
        else guestContextId = newContextId("guest")
        persistEphemeralContextIds()
    }

    private fun clearAllEphemeralContexts() {
        if (!::privateContextId.isInitialized || !::guestContextId.isInitialized) return
        val runtime = GeckoRuntime.getDefault(applicationContext)
        listOf(privateContextId, guestContextId).forEach { id ->
            runCatching { runtime.getStorageController().clearDataForSessionContext(id) }
        }
        ephemeralContextPrefs().edit().remove(KEY_CONTEXT_IDS).commit()
    }

    private fun restoreOrCreateTabs() {
        val restored = tabRepository.restore()
        tabManager = BrowserTabManager(restored, tabRepository.restoreActiveId())
        if (tabManager.count() == 0) tabManager.create(TabMode.NORMAL, settings.read().homePage)
        val active = tabManager.activeTabId ?: tabManager.all().first().id
        selectTab(active)
    }

    private fun createEngine(tab: BrowserTab, load: Boolean): GeckoBrowserEngine {
        val engine = GeckoBrowserEngine(this, privateMode = tab.mode != TabMode.NORMAL,
            contextId = contextIdFor(tab.mode))
        engines[tab.id] = engine
        engine.onFilePrompt = { prompt ->
            pendingFilePrompt?.let { old -> pendingFileResult?.complete(old.dismiss()) }
            val result = GeckoResult<PromptResponse>()
            pendingFilePrompt = prompt; pendingFileResult = result
            if (prompt.type == FilePrompt.Type.FOLDER) folderPicker.launch(null)
            else filePicker.launch(prompt.mimeTypes?.takeIf { it.isNotEmpty() } ?: arrayOf("*/*"))
            result
        }
        engine.onExternalResponse = { response -> saveExternalResponse(response) }
        engine.onPageStarted = { url -> runOnUiThread {
            val tabState = tabManager.find(tab.id) ?: return@runOnUiThread
            tabManager.update(tab.id) { it.copy(url = url, title = url, isLoading = false, progress = 100) }
            if (tab.id == tabManager.activeTabId) {
                currentUrl = url; address.setText(url); status.text = "Nova · ${tab.mode.name.lowercase().replaceFirstChar { it.uppercase() }} · Gecko"
            }
            if (tabState.mode == TabMode.NORMAL && (url.startsWith("http://") || url.startsWith("https://"))) {
                history.record(url, url, EngineType.GECKO)
            }
            persistTabs(); updateTabCount()
        } }
        engine.onPageError = { failed -> runOnUiThread {
            if (tab.id == tabManager.activeTabId) status.text = "Couldn't load ${failed ?: tab.url}"
            Toast.makeText(this, "Page failed to load. Check your connection or retry.", Toast.LENGTH_LONG).show()
        } }
        engine.onCrashRecovered = { runOnUiThread {
            if (tab.id == tabManager.activeTabId) status.text = "Nova · Page restored after engine recovery"
            Toast.makeText(this, "The page process restarted. Reload if needed.", Toast.LENGTH_LONG).show()
        } }
        if (load && tab.url.isNotBlank() && tab.url != "about:home") engine.loadUrl(tab.url)
        return engine
    }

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
        currentUrl = selected.url
        activeWorkspace = selected.workspace
        address.setText(selected.url.takeUnless { it == "about:home" } ?: "")
        status.text = "Nova · ${selected.mode.name.lowercase().replaceFirstChar { it.uppercase() }} · Gecko"
        updateTabCount(); persistTabs(); enforceLiveEngineBudget(id)
        if (selected.url == "about:home") navigate(settings.read().homePage)
    }

    private fun createTab(mode: TabMode = TabMode.NORMAL, url: String = settings.read().homePage) {
        if (!tabManager.canCreate(mode)) {
            Toast.makeText(this, "You can keep up to ${BrowserTabManager.MAX_NORMAL_TABS} normal tabs. Close one before creating another.", Toast.LENGTH_LONG).show()
            return
        }
        val tab = tabManager.create(mode, url)
        tabManager.setWorkspace(tab.id, activeWorkspace)
        selectTab(tab.id)
        navigate(url)
    }

    /** Keep at most five live Gecko sessions; older background tabs reopen at their last URL. */
    private fun enforceLiveEngineBudget(activeId: String) {
        while (engines.size > MAX_LIVE_ENGINES) {
            val candidate = engines.keys.filter { it != activeId }
                .minByOrNull { id -> tabManager.find(id)?.lastAccessedAt ?: Long.MIN_VALUE } ?: break
            engines.remove(candidate)?.let { old ->
                old.setActive(false)
                runCatching { old.close() }
            }
        }
    }

    private fun closeTab(id: String) {
        val closingMode = tabManager.find(id)?.mode ?: TabMode.NORMAL
        engines.remove(id)?.close()
        val next = tabManager.close(id)
        clearModeContextIfUnused(closingMode)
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
            menu.add("Download current page").setOnMenuItemClickListener { downloadCurrentPage(); true }
            menu.add("Reload").setOnMenuItemClickListener { browser.reload(); true }
            show()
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
        currentUrl = url; address.setText(url)
        val load = runCatching { browser.loadUrl(url) }
        if (load.isFailure) { status.text = "Page could not be opened"; Toast.makeText(this, "Could not open this page", Toast.LENGTH_SHORT).show(); return }
        tabManager.update(active.id) { it.copy(url = url, title = url, isLoading = true, progress = 0) }
        if (active.mode == TabMode.NORMAL) history.record(url, url, EngineType.GECKO)
        persistTabs(); status.text = "Nova · Loading · Gecko"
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
                        if (activeTransfer) downloads.cancel(record) else downloads.removeRecord(record)
                        refresh()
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

    private fun showSettings() {
        val current = settings.read()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val home = EditText(this).apply { hint = "Homepage URL"; setText(current.homePage) }
        val provider = Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, SearchProvider.values().map { it.label }); setSelection(SearchProvider.values().indexOf(current.searchProvider)) }
        box.addView(TextView(this).apply { text = "Homepage"; setTextColor(Color.WHITE) }); box.addView(home)
        box.addView(TextView(this).apply { text = "Search provider"; setTextColor(Color.WHITE) }); box.addView(provider)
        AlertDialog.Builder(this).setTitle("Nova settings").setView(box).setPositiveButton("Save") { _, _ ->
            val value = home.text.toString().trim()
            val valid = runCatching { URI(value).let { it.scheme in listOf("http", "https") && !it.host.isNullOrBlank() } }.getOrDefault(false)
            if (!valid) Toast.makeText(this, "Homepage must be a valid HTTP(S) address", Toast.LENGTH_LONG).show()
            else settings.update { it.copy(homePage = value, searchProvider = SearchProvider.values()[provider.selectedItemPosition]) }
        }.setNegativeButton("Cancel", null).show()
    }
    private fun chooseSearchProvider() = showSettings()

    private fun shareCurrentPage() {
        val share = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, currentUrl) }
        runCatching { startActivity(Intent.createChooser(share, "Share page")) }
            .onFailure { Toast.makeText(this, "No app is available to share this page", Toast.LENGTH_SHORT).show() }
    }
    private fun downloadCurrentPage() {
        val id = downloads.enqueue(currentUrl, currentUrl)
        Toast.makeText(this, if (id == null) "This page cannot be downloaded" else "Download started", Toast.LENGTH_SHORT).show()
    }
    private fun simpleWatcher(onChange: () -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) = onChange()
    }

    @Deprecated("Use the browser toolbar navigation controls")
    override fun onBackPressed() { if (::browser.isInitialized) browser.goBack() else super.onBackPressed() }

    override fun onPause() {
        persistTabs()
        if (::browser.isInitialized) browser.setActive(false)
        super.onPause()
    }
    override fun onResume() {
        super.onResume()
        if (::browser.isInitialized) browser.setActive(true)
    }
    override fun onDestroy() {
        persistTabs()
        pendingFilePrompt?.let { prompt -> pendingFileResult?.complete(prompt.dismiss()) }
        pendingFilePrompt = null; pendingFileResult = null
        engines.values.toList().forEach { runCatching { it.close() } }; engines.clear()
        clearAllEphemeralContexts()
        downloadExecutor.shutdown()
        super.onDestroy()
    }
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val MAX_LIVE_ENGINES = 5
        const val KEY_CONTEXT_IDS = "context_ids"
    }
}
