package com.nova.browser.ai

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.speech.RecognizerIntent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.nova.browser.MainActivity
import com.nova.browser.MainActivity.PageSummaryRequest
import com.nova.browser.NOVA_HOME_URL
import com.nova.browser.closeTab
import com.nova.browser.data.SearchProvider
import com.nova.browser.engine.BrowserNetworkRoute
import com.nova.browser.engine.BrowserNetworkRoutingPolicy
import com.nova.browser.engine.TabMode
import com.nova.browser.navigate
import com.nova.browser.persistTabs
import com.nova.browser.selectTab
import com.nova.browser.showAiKeyManager
import com.nova.browser.showAiKeyPrompt
import com.nova.browser.updateTabCount
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicBoolean

/** Owns the AI assistant screen while delegating browser state to MainActivity. */
internal fun MainActivity.showAiAssistantScreen() {
    val host = this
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
        adapter = ArrayAdapter(host, android.R.layout.simple_spinner_dropdown_item, providers.map { it.label })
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
                    AlertDialog.Builder(host).setTitle("${provider.label} models").setItems(models.toTypedArray()) { _, index ->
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
            context = host,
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
                    AlertDialog.Builder(host)
                        .setTitle("Allow this browser action?")
                        .setView(android.widget.ScrollView(host).apply {
                            isFillViewport = true
                            addView(android.widget.TextView(host).apply {
                                text = BrowserAgentConfirmationFormatter.format(action, tab.url)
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
                        AlertDialog.Builder(host)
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
                    val builder = AlertDialog.Builder(host).setTitle(if (uncertain) "Saved task needs a fresh start" else "Resume saved task?").setMessage(message)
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
        if (pageRequest == null && BrowserAgentRequestIntent.isExplicit(cleanPrompt)) {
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
                    Canvas(bitmap).apply { scale(factor, factor); view.draw(this) }; aiAttachmentProcessor.encodeAiBitmap(bitmap, "Current page screenshot")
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

