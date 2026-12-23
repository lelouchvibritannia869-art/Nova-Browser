package com.nova.browser

import android.view.View
import android.widget.Toast
import androidx.appcompat.widget.PopupMenu
import com.nova.browser.engine.CefriumBrowserEngine
import com.nova.browser.engine.EngineType
import com.nova.browser.engine.PictureInPicturePolicy
import com.nova.browser.engine.TabMode
import com.nova.browser.ui.navigation.BrowserFindInPageUi
import com.nova.browser.ui.settings.BrowserQuickSettingsUi
import com.nova.browser.ui.settings.chooseSearchProvider
import com.nova.browser.ui.settings.showFirewallSettings
import com.nova.browser.ui.settings.showSettings
import com.nova.browser.ui.settings.showSitePrivacySettings

internal fun MainActivity.showQuickSettings() {
    if (!isBrowserReady || !isSettingsReady || !isBrowserContainerReady) return
    BrowserQuickSettingsUi(
        context = this,
        settings = settings,
        isCefriumEngine = browser is CefriumBrowserEngine,
        tabManager = tabManager,
        desktopMode = desktopMode,
        dp = ::dp,
        actions = BrowserQuickSettingsUi.Actions(
            restartLiveSessionsForPrivacyChange = this::restartLiveSessionsForPrivacyChange,
            setDesktopMode = desktopModeAction::setEnabled,
            showFirewallSettings = ::showFirewallSettings,
            showAiAssistant = ::showAiAssistant,
            showSitePrivacySettings = ::showSitePrivacySettings,
            showDownloads = ::showDownloads,
            showBookmarks = ::showBookmarks,
            showReadingList = ::showReadingList,
            showHistory = ::showHistory,
            showSettings = ::showSettings
        )
    ).show()
}

internal fun MainActivity.showMenu(anchor: View) {
    PopupMenu(this, anchor).apply {
        menu.add("New tab").setOnMenuItemClickListener { createTab(); true }
        menu.add("New private tab").setOnMenuItemClickListener { createTab(TabMode.PRIVATE); true }
        menu.add("New guest tab").setOnMenuItemClickListener { createTab(TabMode.GUEST); true }
        menu.add("All tabs / groups").setOnMenuItemClickListener { showTabs(); true }
        menu.add("Bookmarks").setOnMenuItemClickListener { showBookmarks(); true }
        if (tabManager.active()?.mode == TabMode.NORMAL) {
            menu.add("Reading list").setOnMenuItemClickListener { showReadingList(); true }
            menu.add("Save to Reading List").setOnMenuItemClickListener { addCurrentToReadingList(); true }
        }
        menu.add("History").setOnMenuItemClickListener { showHistory(); true }
        menu.add("Downloads").setOnMenuItemClickListener { showDownloads(); true }
        menu.add("Nova Firewall").setOnMenuItemClickListener { showFirewallSettings(); true }
        menu.add("Password vault").setOnMenuItemClickListener { openPasswordVault(); true }
        menu.add("Nova account").setOnMenuItemClickListener { showNovaAccount(); true }
        menu.add("AI assistant").setOnMenuItemClickListener { showAiAssistant(); true }
        menu.add("AI provider API keys").setOnMenuItemClickListener { showAiKeyManager(); true }
        menu.add("Generate AI image").setOnMenuItemClickListener { showAiImageGenerator(); true }
        menu.add("News & sports").setOnMenuItemClickListener { showNewsFeed(); true }
        menu.add("Add bookmark").setOnMenuItemClickListener { addCurrentBookmark(); true }
        menu.add("Group current tab").setOnMenuItemClickListener { promptGroupCurrent(); true }
        menu.add("Move to workspace").setOnMenuItemClickListener { promptWorkspaceCurrent(); true }
        if (splitSecondaryTabId == null) {
            menu.add("Split view").apply {
                isEnabled = tabManager.active()?.mode == TabMode.NORMAL
                setOnMenuItemClickListener { promptSplitView(); true }
            }
        } else {
            menu.add("Swap split panes").setOnMenuItemClickListener { swapSplitViewPanes(); true }
            menu.add("Exit split view").setOnMenuItemClickListener { exitSplitView(); true }
        }
        menu.add("Search engine").setOnMenuItemClickListener { chooseSearchProvider(); true }
        menu.add("Homepage and settings").setOnMenuItemClickListener { showSettings(); true }
        menu.add("Reader view").apply {
            isEnabled = currentUrl.startsWith("https://") || currentUrl.startsWith("http://")
            setOnMenuItemClickListener { showReaderView(); true }
        }
        menu.add("Translate page to English").apply {
            isEnabled = currentUrl.startsWith("https://") || currentUrl.startsWith("http://")
            setOnMenuItemClickListener { confirmTranslateCurrentPage(); true }
        }
        menu.add("Site privacy settings").apply {
            isEnabled = browser is CefriumBrowserEngine && tabManager.active()?.mode == TabMode.NORMAL
            setOnMenuItemClickListener { showSitePrivacySettings(); true }
        }
        menu.add(if (desktopMode) "Mobile site" else "Desktop site").setOnMenuItemClickListener {
            desktopMode = !desktopMode; browser.setDesktopMode(desktopMode)
            Toast.makeText(this@showMenu, if (desktopMode) "Desktop site enabled" else "Mobile site enabled", Toast.LENGTH_SHORT).show(); true
        }
        menu.add("Share page").setOnMenuItemClickListener { shareCurrentPage(); true }
        menu.add("Download current page").setOnMenuItemClickListener { downloadCurrentPage(); true }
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
        menu.add("Find in page").apply {
            isEnabled = currentUrl.startsWith("https://") || currentUrl.startsWith("http://")
            setOnMenuItemClickListener { showFindInPage(); true }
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
            isEnabled = browser.canSafelyHandoffCurrentPage() && browser.type == EngineType.CEFRIUM &&
                (browser as? CefriumBrowserEngine)?.isOfflineMode() != true && !settings.read().oneVpnEnabled
            setOnMenuItemClickListener { handoffCurrentPageToGecko(); true }
        }
        menu.add("Picture in picture").apply {
            isEnabled = isBrowserReady && PictureInPicturePolicy.canEnter(
                tabManager.active()?.mode, browser.isMediaPlaying()
            )
            setOnMenuItemClickListener { enterBrowserPictureInPicture(); true }
        }
        menu.add("Reload").setOnMenuItemClickListener { browser.reload(); true }
        show()
    }
}

internal fun MainActivity.showFindInPage() {
    if (!isBrowserReady) return
    val engine = browser
    val tabId = tabManager.activeTabId ?: return
    BrowserFindInPageUi(
        context = this,
        engine = engine,
        tabId = tabId,
        currentPageGeneration = { pageGenerations[tabId] ?: 0L },
        isCurrentEngine = { isBrowserReady && browser === engine },
        isActiveTab = { tabManager.activeTabId == tabId },
        onPageInvalidationChanged = findInPageInvalidationRegistry::register,
        clearPageInvalidation = findInPageInvalidationRegistry::clearIfCurrent,
        dp = ::dp
    ).show()
}
