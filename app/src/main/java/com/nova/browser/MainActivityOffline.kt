package com.nova.browser

import android.app.AlertDialog
import android.view.View
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.Toast
import com.nova.browser.data.NavigationHistoryPolicy
import com.nova.browser.engine.BrowserEngine
import com.nova.browser.engine.BrowserEngineEvictionPolicy
import com.nova.browser.engine.CefriumBrowserEngine
import com.nova.browser.engine.EngineType
import com.nova.browser.engine.TabMode

internal fun MainActivity.saveCurrentPageOffline() {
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

internal fun MainActivity.showOfflinePages() {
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

internal fun MainActivity.showPageDataUsage() {
    val engine = browser as? CefriumBrowserEngine ?: return
    val usage = engine.pageDataUsage()
    val usageSummary = if (usage.isAvailable) {
        "Bytes received from the network for this page: ${formatBytes(usage.bytesReceived)}\n" +
            "Data Saver-blocked requests: ${usage.blockedRequests}"
    } else {
        "Page data usage is unavailable for this document. Reload the page to collect fresh totals."
    }
    AlertDialog.Builder(this).setTitle("Page data usage")
        .setMessage("$usageSummary\n\nThe byte count comes from Cefrium's completed-resource network callbacks. Blocked request counts are not converted into estimated bytes saved. Data Saver currently blocks images, media and prefetches on Cefrium normal tabs.")
        .setPositiveButton("Done", null).show()
}

internal fun MainActivity.isSameActiveNavigation(tabId: String, engine: BrowserEngine, url: String): Boolean {
    val current = tabManager.find(tabId) ?: return false
    return tabManager.activeTabId == tabId && engines[tabId] === engine &&
        isBrowserReady && browser === engine && current.url == url && currentUrl == url
}

internal fun MainActivity.handoffCurrentPageToGecko(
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
    if (!handoffIsStillEligible() || engines[active.id] !== source || !isBrowserReady || browser !== source) {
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
