package com.nova.browser

import android.app.AlertDialog
import android.content.res.Configuration
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import com.nova.browser.engine.BrowserEngine
import com.nova.browser.engine.BrowserEngineEvictionPolicy
import com.nova.browser.engine.SplitViewPolicy
import com.nova.browser.engine.TabMode

internal fun MainActivity.renderBrowserPanes() {
    val primaryId = tabManager.activeTabId
    val secondaryId = splitSecondaryTabId
    val primaryEngine = primaryId?.let { engines[it] } ?: if (isBrowserReady) browser else null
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

internal fun MainActivity.promptSplitView() {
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

internal fun MainActivity.enterSplitView(secondaryId: String) {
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

internal fun MainActivity.swapSplitViewPanes() {
    val secondaryId = splitSecondaryTabId ?: return
    selectTab(secondaryId)
}

internal fun MainActivity.exitSplitView(releaseSecondaryEngine: Boolean = true): Boolean {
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
