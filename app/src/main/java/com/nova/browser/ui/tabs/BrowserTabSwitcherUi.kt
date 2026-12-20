package com.nova.browser.ui.tabs

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.widget.PopupMenu
import com.nova.browser.engine.BrowserTab
import com.nova.browser.engine.BrowserTabManager
import com.nova.browser.ui.CurrentValueProvider
import com.nova.browser.ui.CurrentTabSwitcherState
import com.nova.browser.engine.TabMode
import com.nova.browser.data.BrowserSettingsRepository

/** Owns the tab-switcher presentation; navigation and tab lifecycle remain in MainActivity. */
internal class BrowserTabSwitcherUi(
    private val context: Context,
    private val tabManagerProvider: CurrentValueProvider<BrowserTabManager>,
    private val settings: BrowserSettingsRepository,
    private val dp: (Int) -> Int,
    private val simpleWatcher: (() -> Unit) -> TextWatcher,
    private val onSelectTab: (String) -> Boolean,
    private val onCreateTab: (TabMode, String) -> Unit,
    private val onCloseTab: (String) -> Boolean,
    private val onShowTabActions: (BrowserTab) -> Unit
) {
    private val tabSwitcherState = CurrentTabSwitcherState(
        managerProvider = tabManagerProvider,
        allTabs = { it.all() },
        activeTabId = { it.activeTabId }
    )

    fun show() {
        val light = settings.read().homePageTheme.name == "LIGHT"
        val page = if (light) Color.rgb(245, 244, 248) else Color.rgb(23, 21, 29)
        val surface = if (light) Color.WHITE else Color.rgb(36, 33, 44)
        val foreground = if (light) Color.rgb(64, 56, 74) else Color.rgb(231, 225, 239)
        val muted = if (light) Color.rgb(130, 123, 137) else Color.rgb(184, 177, 194)
        val accent = Color.rgb(155, 134, 200)
        val border = if (light) Color.rgb(234, 230, 239) else Color.rgb(56, 51, 66)
        val dialog = android.app.Dialog(context)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
            setBackgroundColor(page)
        }
        fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
            this.text = text; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        fun control(text: String, description: String, onClick: () -> Unit) = TextView(context).apply {
            this.text = text; contentDescription = description; textSize = 23f
            gravity = Gravity.CENTER; setTextColor(accent)
            setPadding(dp(8), 0, dp(8), 0); minWidth = dp(40); minHeight = dp(42)
            setOnClickListener { onClick() }
        }
        var selectedMode = TabMode.NORMAL
        var gridMode = true
        var searchVisible = false
        val search = EditText(context).apply {
            hint = "Search tabs by title or address"; setSingleLine(true)
            textSize = 14f; setTextColor(foreground); setHintTextColor(muted)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(surface); cornerRadius = dp(15).toFloat(); setStroke(dp(1), border)
            }
            visibility = View.GONE
        }
        val title = label("Your tabs", 23f, foreground, true)
        val subtitle = label("", 12f, muted)
        val headerText = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(title); addView(subtitle) }
        val header = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(headerText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val scroll = ScrollView(context).apply { isFillViewport = true; clipToPadding = false }
        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(14), 0, dp(24)) }
        scroll.addView(content)
        val tabsBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = android.graphics.drawable.GradientDrawable().apply { setColor(surface); cornerRadius = dp(24).toFloat() }
        }
        val chipViews = linkedMapOf<TabMode, TextView>()
        var refreshTabs: () -> Unit = {}
        val searchRow = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val sectionRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val sectionTitle = label("Normal browsing", 13f, muted, true)
        sectionRow.addView(sectionTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val layoutToggle = control("▦", "Switch grid or list layout") { gridMode = !gridMode; refreshTabs() }
        sectionRow.addView(layoutToggle)
        fun rounded(color: Int, stroke: Int = color, radius: Int = 16) = android.graphics.drawable.GradientDrawable().apply {
            setColor(color); cornerRadius = dp(radius).toFloat(); setStroke(dp(1), stroke)
        }
        fun addTabCard(parent: LinearLayout, tab: BrowserTab, compact: Boolean) {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(9), dp(9), dp(9), dp(9))
                background = rounded(surface, if (tab.id == tabSwitcherState.activeTabId()) accent else border, 17)
                isClickable = true; isFocusable = true
                setOnClickListener { dialog.dismiss(); onSelectTab(tab.id) }
                setOnLongClickListener { onShowTabActions(tab); true }
            }
            if (!compact) {
                val preview = FrameLayout(context).apply {
                    background = rounded(if (light) Color.rgb(247, 245, 250) else Color.rgb(29, 26, 36), border, 11)
                }
                val host = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(9), dp(10), dp(8)) }
                val previewTop = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                val dot = TextView(context).apply {
                    text = tab.title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "N"
                    textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                    background = rounded(accent, accent, 8)
                    layoutParams = LinearLayout.LayoutParams(dp(27), dp(27))
                }
                previewTop.addView(dot)
                previewTop.addView(label("  NOVA", 10f, muted, true))
                host.addView(previewTop)
                val previewTitle = label(tab.title.take(48), 13f, foreground, true)
                previewTitle.maxLines = 2
                val previewUrl = label(tab.url.removePrefix("https://").removePrefix("http://").take(48), 10f, muted)
                val spacer = View(context); host.addView(spacer, LinearLayout.LayoutParams(1, dp(9)))
                host.addView(previewTitle); host.addView(previewUrl)
                preview.addView(host, FrameLayout.LayoutParams(-1, -1))
                val close = TextView(context).apply {
                    text = "×"; textSize = 19f; gravity = Gravity.CENTER; setTextColor(muted)
                    background = rounded(surface, border, 20)
                    layoutParams = FrameLayout.LayoutParams(dp(28), dp(28), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(5), dp(5), 0) }
                    setOnClickListener { onCloseTab(tab.id); refreshTabs() }
                    contentDescription = "Close ${tab.title}"
                }
                preview.addView(close)
                card.addView(preview, LinearLayout.LayoutParams(-1, dp(112)))
            }
            val info = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, 0) }
            val details = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val name = label(tab.title.ifBlank { "New tab" }, 13f, foreground, true); name.maxLines = 1; name.ellipsize = android.text.TextUtils.TruncateAt.END
            val addressText = label(tab.url.removePrefix("https://").removePrefix("http://").take(42), 10f, muted); addressText.maxLines = 1; addressText.ellipsize = android.text.TextUtils.TruncateAt.END
            details.addView(name); details.addView(addressText)
            info.addView(details, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (tab.id == tabSwitcherState.activeTabId()) info.addView(label("ACTIVE", 8f, accent, true))
            card.addView(info)
            parent.addView(card)
        }
        refreshTabs = refreshTabs@{
            val count = tabSwitcherState.tabs().count { it.mode == selectedMode }
            val modeName = when (selectedMode) { TabMode.NORMAL -> "Normal"; TabMode.PRIVATE -> "Private"; TabMode.GUEST -> "Guest" }
            title.text = "Your tabs"
            subtitle.text = "$count ${if (count == 1) "tab" else "tabs"} · $modeName"
            sectionTitle.text = when (selectedMode) {
                TabMode.NORMAL -> "Normal browsing"
                TabMode.PRIVATE -> "Private browsing"
                TabMode.GUEST -> "Guest browsing · Tor protected"
            }
            chipViews.forEach { (mode, chip) ->
                val active = mode == selectedMode
                chip.setTextColor(if (active) Color.WHITE else accent)
                chip.background = rounded(if (active) accent else Color.TRANSPARENT, if (active) accent else Color.TRANSPARENT, 22)
                chip.alpha = if (active) 1f else .92f
            }
            content.removeAllViews()
            if (selectedMode != TabMode.NORMAL) {
                val note = when (selectedMode) {
                    TabMode.PRIVATE -> "Private browsing opens in its own GeckoView session. It does not use Tor, and its pages are not mixed with Normal tabs. Tap + to start a Private session."
                    TabMode.GUEST -> "Guest browsing uses an isolated GeckoView session through Tor. If Tor is unavailable, Nova will not connect directly. Tap + to start a Guest session."
                    else -> ""
                }
                val empty = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                    setPadding(dp(24), dp(44), dp(24), dp(44)); background = rounded(surface, border, 20)
                }
                empty.addView(label(if (selectedMode == TabMode.PRIVATE) "Private session" else "Guest session", 18f, foreground, true))
                val message = label(note, 13f, muted); message.gravity = Gravity.CENTER; message.setPadding(0, dp(10), 0, 0)
                empty.addView(message)
                content.addView(empty, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
                return@refreshTabs
            }
            val query = search.text.toString().trim().lowercase()
            val rows = tabSwitcherState.tabs().filter { tab -> tab.mode == TabMode.NORMAL &&
                (query.isBlank() || tab.title.lowercase().contains(query) || tab.url.lowercase().contains(query))
            }.sortedByDescending { it.lastAccessedAt }
            if (rows.isEmpty()) {
                val empty = label(if (query.isBlank()) "No normal tabs yet. Tap + to open one." else "No tabs match your search.", 14f, muted)
                empty.gravity = Gravity.CENTER; empty.setPadding(dp(20), dp(54), dp(20), dp(54))
                content.addView(empty)
                return@refreshTabs
            }
            if (gridMode) {
                rows.chunked(2).forEach { pair ->
                    val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP }
                    pair.forEach { tab ->
                        val holder = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                        addTabCard(holder, tab, false)
                        row.addView(holder, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (pair.indexOf(tab) == 0) rightMargin = dp(6) else leftMargin = dp(6)
                            bottomMargin = dp(12)
                        })
                    }
                    if (pair.size == 1) row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                    content.addView(row)
                }
            } else {
                rows.forEach { tab ->
                    val row = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(12), dp(12), dp(12)); background = rounded(surface, border, 14); isClickable = true; setOnClickListener { dialog.dismiss(); onSelectTab(tab.id) } }
                    val line = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    val info = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                    info.addView(label(tab.title, 14f, foreground, true)); info.addView(label(tab.url.take(80), 11f, muted))
                    line.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    val close = control("×", "Close ${tab.title}") { onCloseTab(tab.id); refreshTabs() }
                    line.addView(close); row.addView(line)
                    row.setOnLongClickListener { onShowTabActions(tab); true }
                    content.addView(row, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(9) })
                }
            }
        }
        listOf(TabMode.NORMAL, TabMode.PRIVATE, TabMode.GUEST).forEach { mode ->
            val chip = TextView(context).apply {
                text = when (mode) { TabMode.NORMAL -> "Normal"; TabMode.PRIVATE -> "Private"; TabMode.GUEST -> "Guest" }
                textSize = 12f; gravity = Gravity.CENTER; setPadding(dp(13), dp(10), dp(13), dp(10)); isClickable = true
                setOnClickListener { selectedMode = mode; refreshTabs() }
            }
            chipViews[mode] = chip
            tabsBar.addView(chip, LinearLayout.LayoutParams(0, dp(40), 1f))
        }
        header.addView(control("+", "Add tab") {
            dialog.dismiss()
            onCreateTab(selectedMode, settings.read().homePage)
        })
        header.addView(control("⌕", "Search tabs") {
            searchVisible = !searchVisible; search.visibility = if (searchVisible) View.VISIBLE else View.GONE
            if (searchVisible) { search.requestFocus(); val imm = context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager; imm.showSoftInput(search, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT) }
        })
        val more = control("⋮", "More tab options") { }
        more.setOnClickListener {
            PopupMenu(context, more).apply {
                menu.add(if (gridMode) "Switch to list view" else "Switch to grid view").setOnMenuItemClickListener { gridMode = !gridMode; refreshTabs(); true }
                menu.add("Close tab switcher").setOnMenuItemClickListener { dialog.dismiss(); true }
                show()
            }
        }
        header.addView(more)
        searchRow.addView(search)
        search.addTextChangedListener(simpleWatcher { refreshTabs() })
        root.addView(header)
        root.addView(tabsBar, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(17) })
        root.addView(searchRow, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        root.addView(sectionRow, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(15); bottomMargin = dp(8) })
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        dialog.setContentView(root)
        dialog.setOnDismissListener { }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(page))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            statusBarColor = page; navigationBarColor = page
            decorView.systemUiVisibility = if (light) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
        }
        refreshTabs()
    }
}
