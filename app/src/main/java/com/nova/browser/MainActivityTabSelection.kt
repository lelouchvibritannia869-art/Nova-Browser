package com.nova.browser

import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import com.nova.browser.engine.BrowserEngine
import com.nova.browser.engine.BrowserTabManager
import com.nova.browser.engine.BrowserTabRestorePolicy
import com.nova.browser.engine.CefriumBrowserEngine
import com.nova.browser.engine.TabMode

internal fun MainActivity.refreshTabsAfterBrowserSync() {
    pendingPageSummaryRequest = null
    if (!isTabManagerReady || !isTabRepositoryReady || !isBrowserContainerReady) return
    val oldTabs = tabManager.all()
    val oldActive = tabManager.active()
    val restoredState = BrowserTabRestorePolicy.afterSync(
        restoredTabs = tabRepository.restore(),
        existingTabs = oldTabs,
        existingActiveId = oldActive?.id,
        persistedActiveId = tabRepository.restoreActiveId()
    )
    val nextTabs = restoredState.tabs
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
    tabManager = BrowserTabManager(nextTabs, restoredState.activeTabId)
    if (nextTabs.isEmpty()) tabManager.create(TabMode.NORMAL, settings.read().homePage)
    val selected = tabManager.activeTabId ?: tabManager.all().first().id
    selectTab(selected)
    Toast.makeText(this, "Synced bookmarks, history and tabs updated", Toast.LENGTH_SHORT).show()
}

internal fun MainActivity.restoreOrCreateTabs() {
    val restoredState = BrowserTabRestorePolicy.initial(
        tabRepository.restore(), tabRepository.restoreActiveId()
    )
    tabManager = BrowserTabManager(restoredState.tabs, restoredState.activeTabId)
    if (tabManager.count() == 0) tabManager.create(TabMode.NORMAL, settings.read().homePage)
    val active = tabManager.activeTabId ?: tabManager.all().first().id
    selectTab(active)
}

internal fun MainActivity.discardEngineAfterFailedActivation(id: String, engine: BrowserEngine) {
    runCatching { engine.setActive(false) }
    if (runCatching { engine.close() }.isSuccess) {
        engines.remove(id, engine)
        invalidatedEngineIds.remove(id)
    } else {
        // Never reuse an engine whose routing/configuration may be stale.
        invalidatedEngineIds += id
    }
}

internal fun MainActivity.selectTab(id: String): Boolean {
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
        if (existing == null) {
            engines[id] = engine
            observeEngineState(id, engine)
        }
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

internal fun MainActivity.restoreTabEngine(id: String): Boolean {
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
        observeEngineState(id, restored)
    }.isSuccess
}
