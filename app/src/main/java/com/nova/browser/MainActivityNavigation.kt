package com.nova.browser

import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.net.Uri
import android.util.Rational
import android.widget.Toast
import com.nova.browser.engine.PictureInPicturePolicy
import com.nova.browser.engine.TabMode
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt

internal fun MainActivity.navigateInput(input: String) {
    val raw = input.trim(); if (raw.isEmpty()) return
    val resolved = runCatching { com.nova.browser.engine.NovaCore.resolveNavigation(raw) }.getOrNull()
    if (resolved == null) { Toast.makeText(this, "This address is not supported", Toast.LENGTH_SHORT).show(); return }
    val target = BrowserNavigationInputPolicy.searchTarget(resolved, settings.read().searchProvider.template)
    navigate(target)
}

internal fun MainActivity.navigate(url: String) {
    if (!isBrowserReady) return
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

internal fun MainActivity.completeFilePrompt(uris: List<Uri>) {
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

internal fun MainActivity.completeFolderPrompt(uri: Uri?) {
    val pending = pendingFilePrompt ?: return
    pendingFilePrompt = null
    val ownerStillExists = tabManager.find(pending.tabId) != null && engines[pending.tabId] === pending.engine
    pending.result.complete(if (!ownerStillExists || uri == null) pending.prompt.dismiss() else pending.prompt.confirm(this, uri))
}

internal fun MainActivity.downloadCurrentPage() {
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

    val active = tabManager.active() ?: return
    val displayName = active.title.takeIf { it.isNotBlank() && it != active.url }
        ?: Uri.parse(currentUrl).lastPathSegment?.takeIf { it.isNotBlank() }
        ?: "Nova download"
    AlertDialog.Builder(this)
        .setTitle("Download file?")
        .setMessage("Download the current page using Android Download Manager?\n\n$displayName")
        .setPositiveButton("Download") { _, _ ->
            if (isFinishing || isDestroyed || tabManager.active()?.id != active.id) return@setPositiveButton
            val id = downloads.enqueue(currentUrl, displayName)
            Toast.makeText(this, if (id == null) "This page cannot be downloaded" else "Download started", Toast.LENGTH_SHORT).show()
        }
        .setNegativeButton("Cancel", null)
        .show()
}

internal fun MainActivity.enterBrowserPictureInPicture() {
    if (!isBrowserReady || !PictureInPicturePolicy.canEnter(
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
