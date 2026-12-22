package com.nova.browser

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import com.nova.browser.ai.AiConversationGenerationRegistry
import com.nova.browser.engine.BrowserEngineBudgetController
import com.nova.browser.engine.BrowserTabManager
import com.nova.browser.engine.EphemeralContextRegistry
import com.nova.browser.engine.SplitViewPolicy
import com.nova.browser.engine.TabMode

internal fun MainActivity.launchIsolatedMode(mode: TabMode, url: String) {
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

internal fun MainActivity.createTab(mode: TabMode = TabMode.NORMAL, url: String = settings.read().homePage) {
    if (mode == TabMode.PRIVATE || mode == TabMode.GUEST) {
        launchIsolatedMode(mode, url)
        return
    }
    createTabInternal(mode, url)
}

internal fun MainActivity.createTabInternal(mode: TabMode, url: String) {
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

internal fun MainActivity.enforceLiveEngineBudget(activeId: String) {
    val secondaryId = splitSecondaryTabId
    if (secondaryId != null && SplitViewPolicy.shouldExitOnBudgetChange(liveEngineLimit(), tabManager.find(activeId), tabManager.find(secondaryId))) {
        engines[secondaryId]?.let { runCatching { it.setActive(false) } }
        splitSecondaryTabId = null
        renderBrowserPanes()
        Toast.makeText(this, "Split view closed to stay within the device memory budget.", Toast.LENGTH_SHORT).show()
    }
    val pinnedIds = setOfNotNull(activeId, splitSecondaryTabId)
    while (engines.size > liveEngineLimit()) {
        val candidate = BrowserEngineBudgetController.evictionCandidate(engines.keys, tabManager, pinnedIds) ?: break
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

internal fun MainActivity.closeTab(id: String): Boolean {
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

internal fun MainActivity.persistTabs(removedIds: Set<String> = emptySet()) {
    // The cloud snapshot is already authoritative; never merge-save stale in-memory
    // tabs while a native engine is preventing the UI from applying that snapshot.
    if (pendingBrowserSyncRefresh || !::tabRepository.isInitialized || !isTabManagerReady) return
    runCatching { tabRepository.save(tabManager.all(), tabManager.activeTabId, removedIds) }
        .onFailure { error ->
            android.util.Log.e("NovaBrowser", "Could not persist the current tab snapshot", error)
            if (!isFinishing && !isDestroyed) Toast.makeText(this, "Tabs remain open, but their latest state could not be saved.", Toast.LENGTH_LONG).show()
        }
}

internal fun MainActivity.restartLiveSessionsForPrivacyChange(rollbackSettings: () -> Unit): Boolean {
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
