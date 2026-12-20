package com.nova.browser.ui

/** Reads tab-switcher state from the live manager whenever the dialog renders or refreshes. */
internal class CurrentTabSwitcherState<TManager, TTab>(
    private val managerProvider: CurrentValueProvider<TManager>,
    private val allTabs: (TManager) -> List<TTab>,
    private val activeTabId: (TManager) -> String?
) {
    fun tabs(): List<TTab> = allTabs(managerProvider.current())
    fun activeTabId(): String? = activeTabId(managerProvider.current())
}

internal data class CurrentLibraryPage(val url: String, val title: String)

/** Builds a consistent URL/title pair from the active normal tab at save time. */
internal class CurrentLibraryPageProvider<TManager, TTab>(
    private val managerProvider: CurrentValueProvider<TManager>,
    private val activeTab: (TManager) -> TTab?,
    private val isNormalTab: (TTab) -> Boolean,
    private val url: (TTab) -> String,
    private val title: (TTab) -> String,
    private val fallbackUrl: () -> String
) {
    fun currentPage(): CurrentLibraryPage? {
        val tab = activeTab(managerProvider.current()) ?: return null
        if (!isNormalTab(tab)) return null
        val pageUrl = url(tab).takeIf { it.isNotBlank() } ?: fallbackUrl()
        val pageTitle = title(tab).takeIf { it.isNotBlank() } ?: pageUrl
        return CurrentLibraryPage(pageUrl, pageTitle)
    }
}
