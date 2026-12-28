package com.nova.browser

import android.app.AlertDialog
import android.widget.Toast
import com.nova.browser.data.NavigationHistoryPolicy
import com.nova.browser.engine.BrowserEngine
import com.nova.browser.engine.BrowserEngineFactory
import com.nova.browser.engine.BrowserNetworkRoute
import com.nova.browser.engine.BrowserTab
import com.nova.browser.engine.CefriumBrowserEngine
import com.nova.browser.engine.EngineType
import com.nova.browser.engine.GeckoBrowserEngine
import com.nova.browser.engine.NOVA_QUICK_SETTINGS_URL
import com.nova.browser.engine.TabMode
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse

internal fun MainActivity.createEngine(tab: BrowserTab, load: Boolean): BrowserEngine {
    check(engines[tab.id] == null) { "Tab ${tab.id} already owns a browser engine" }
    check(creatingEngineIds.add(tab.id)) { "Browser engine creation is already in progress for tab ${tab.id}" }
    try {
    val browserSettings = settings.read()
    val created = BrowserEngineFactory(this).create(tab, browserSettings.oneVpnEnabled)
    val route = created.route
    val engine = created.engine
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
        engine.onPageDataUsageChanged = { usage -> runOnUiThread {
            if (tab.id == tabManager.activeTabId && engines[tab.id] === engine) {
                val mode = when {
                    engine.isOfflineMode() -> "Offline copy"
                    route == BrowserNetworkRoute.ONE_VPN -> "1VPN"
                    route == BrowserNetworkRoute.TOR -> "Tor"
                    else -> "Cefrium"
                }
                val usageSummary = if (usage.isAvailable) {
                    "${formatBytes(usage.bytesReceived)} received · ${usage.blockedRequests} requests blocked"
                } else {
                    "Page data unavailable"
                }
                status.text = "Nova · $mode · $usageSummary"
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
                pendingFilePrompt = MainActivity.PendingGeckoFilePrompt(tab.id, engine, prompt, result)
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
        pageGenerations[tab.id] = maxOf(pageGenerations[tab.id] ?: 0L, engine.stateSnapshot.documentGeneration)
        if (tabManager.activeTabId == tab.id) findInPageInvalidationRegistry.invalidate()
        if (pendingPageSummaryRequest?.tabId == tab.id) pendingPageSummaryRequest = null
        val tabState = tabManager.find(tab.id) ?: return@runOnUiThread
        val isNovaHome = url.startsWith("data:text/html;base64,")
        val storedUrl = if (isNovaHome) NOVA_HOME_URL else url
        val pageTitle = if (isNovaHome) "Nova" else url
        tabManager.update(tab.id) { it.copy(url = storedUrl, title = pageTitle) }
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
        val canOfferFallback = tab.mode == TabMode.NORMAL && tab.id == tabManager.activeTabId && isBrowserReady && browser === engine &&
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
    } finally {
        creatingEngineIds.remove(tab.id)
    }
}

internal fun MainActivity.engineLabel(type: EngineType): String = if (type == EngineType.CEFRIUM) "Cefrium" else "Gecko"
