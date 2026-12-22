package com.nova.browser

import android.app.AlertDialog
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import com.nova.browser.engine.BrowserTab
import com.nova.browser.engine.TabMode
import com.nova.browser.ui.tabs.BrowserTabSwitcherUi

internal fun MainActivity.updateTabCount() {
    if (::tabButton.isInitialized && isTabManagerReady) tabButton.text = "${tabManager.count()} tabs"
    updateCompactTabStrip()
}

internal fun MainActivity.updateCompactTabStrip() {
    if (!::compactTabStrip.isInitialized || !::compactTabStripContent.isInitialized || !isTabManagerReady || !::settings.isInitialized) return
    val enabled = settings.read().compactTabSelectorEnabled
    compactTabStrip.visibility = if (enabled) View.VISIBLE else View.GONE
    if (!enabled) return
    compactTabStripContent.removeAllViews()
    val light = settings.read().homePageTheme.name == "LIGHT"
    val foreground = if (light) Color.rgb(64, 56, 74) else Color.rgb(231, 225, 239)
    val muted = if (light) Color.rgb(130, 123, 137) else Color.rgb(184, 177, 194)
    val surface = if (light) Color.WHITE else Color.rgb(36, 33, 44)
    val accent = Color.rgb(155, 134, 200)
    var activeChip: View? = null
    tabManager.all().filter { it.mode == TabMode.NORMAL }.forEach { tab ->
        val selected = tab.id == tabManager.activeTabId
        val chip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), 0, dp(5), 0)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(if (selected) if (light) Color.rgb(241, 235, 250) else Color.rgb(57, 48, 72) else surface)
                cornerRadius = dp(10).toFloat()
                setStroke(dp(if (selected) 1 else 0), if (selected) accent else surface)
            }
            contentDescription = "Switch to ${tab.title}"
            setOnClickListener { selectTab(tab.id) }
        }
        val name = TextView(this).apply {
            text = (tab.title.ifBlank { tab.url.ifBlank { "New tab" } }).take(22)
            textSize = 11f
            setTextColor(if (selected) foreground else muted)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        chip.addView(name, LinearLayout.LayoutParams(dp(92), -2))
        val close = TextView(this).apply {
            text = "×"; textSize = 16f; gravity = Gravity.CENTER
            setTextColor(if (selected) foreground else muted)
            contentDescription = "Close ${tab.title}"
            setPadding(dp(5), 0, dp(2), 0)
            setOnClickListener { closeTab(tab.id) }
        }
        chip.addView(close, LinearLayout.LayoutParams(dp(24), dp(30)))
        compactTabStripContent.addView(chip, LinearLayout.LayoutParams(-2, dp(30)).apply { marginEnd = dp(5) })
        if (selected) activeChip = chip
    }
    val add = TextView(this).apply {
        text = "+"; textSize = 19f; gravity = Gravity.CENTER; setTextColor(accent)
        contentDescription = "Open new tab"
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(surface); cornerRadius = dp(10).toFloat(); setStroke(dp(1), accent)
        }
        setOnClickListener { createTab() }
    }
    compactTabStripContent.addView(add, LinearLayout.LayoutParams(dp(34), dp(30)))
    activeChip?.let { chip -> chip.post {
        val left = chip.left
        val right = chip.right
        val viewportLeft = compactTabStrip.scrollX
        val viewportRight = viewportLeft + compactTabStrip.width
        when {
            left < viewportLeft -> compactTabStrip.smoothScrollTo(left, 0)
            right > viewportRight -> compactTabStrip.smoothScrollTo(right - compactTabStrip.width, 0)
        }
    } }
}

internal fun MainActivity.showTabs() {
    BrowserTabSwitcherUi(
        context = this,
        tabManagerProvider = currentTabManagerProvider,
        settings = settings,
        dp = ::dp,
        simpleWatcher = ::simpleWatcher,
        onSelectTab = this::selectTab,
        onCreateTab = this::createTab,
        onCloseTab = this::closeTab,
        onShowTabActions = this::showTabActions
    ).show()
}

internal fun MainActivity.showTabActions(tab: BrowserTab) {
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

internal fun MainActivity.promptGroupCurrent() { tabManager.active()?.let { tab -> promptText("Group name (blank removes group)", tab.groupName.orEmpty()) { tabManager.setGroup(tab.id, it); persistTabs() } } }

internal fun MainActivity.promptWorkspaceCurrent() { tabManager.active()?.let { tab -> promptText("Workspace name", tab.workspace) { value ->
    if (tabManager.setWorkspace(tab.id, value)) activeWorkspace = value.trim().take(80)
    persistTabs()
} } }

internal fun MainActivity.promptText(title: String, initial: String, onSave: (String) -> Unit) {
    val input = EditText(this).apply { setText(initial); setSelection(text.length); setPadding(dp(16), dp(10), dp(16), dp(10)) }
    AlertDialog.Builder(this).setTitle(title).setView(input).setPositiveButton("Save") { _, _ -> onSave(input.text.toString()) }
        .setNegativeButton("Cancel", null).show()
}
