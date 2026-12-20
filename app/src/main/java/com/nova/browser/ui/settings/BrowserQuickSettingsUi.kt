package com.nova.browser.ui.settings

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.nova.browser.data.BrowserSettings
import com.nova.browser.data.BrowserSettingsRepository
import com.nova.browser.engine.BrowserEngine
import com.nova.browser.engine.CefriumBrowserEngine
import com.nova.browser.engine.BrowserTabManager
import com.nova.browser.engine.EngineType
import com.nova.browser.engine.TabMode

/** Owns the compact quick-settings popup; policy/session restarts remain in MainActivity. */
internal class BrowserQuickSettingsUi(
    private val context: Activity,
    private val settings: BrowserSettingsRepository,
    private val browser: BrowserEngine,
    private val tabManager: BrowserTabManager,
    private val desktopMode: Boolean,
    private val dp: (Int) -> Int,
    private val actions: Actions
) {
    internal data class Actions(
        val restartLiveSessionsForPrivacyChange: ((() -> Unit) -> Boolean),
        val setDesktopMode: (Boolean) -> Unit,
        val showFirewallSettings: () -> Unit,
        val showAiAssistant: () -> Unit,
        val showSitePrivacySettings: () -> Unit,
        val showDownloads: () -> Unit,
        val showBookmarks: () -> Unit,
        val showReadingList: () -> Unit,
        val showHistory: () -> Unit,
        val showSettings: () -> Unit
    )
    fun show() {
        val initial = settings.read()
        val light = initial.homePageTheme.name == "LIGHT"
        val surface = if (light) Color.WHITE else Color.rgb(36, 33, 44)
        val foreground = if (light) Color.rgb(64, 56, 74) else Color.rgb(231, 225, 239)
        val muted = if (light) Color.rgb(130, 123, 137) else Color.rgb(184, 177, 194)
        val outline = if (light) Color.rgb(234, 230, 239) else Color.rgb(56, 51, 66)
        val purple = Color.rgb(155, 134, 200)
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(5), dp(8), dp(5))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(surface)
                cornerRadius = dp(15).toFloat()
                setStroke(dp(1), outline)
            }
        }
        val popup = PopupWindow(panel, dp(224), ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = dp(12).toFloat()
        }
        panel.addView(TextView(context).apply {
            text = "Quick Settings"
            textSize = 12f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(foreground)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(3), 0, 0, dp(4))
        }, LinearLayout.LayoutParams(-1, dp(26)))

        fun addSetting(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean, Switch) -> Unit) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(3), 0, dp(1), 0)
                minimumHeight = dp(30)
            }
            val title = TextView(context).apply {
                text = label
                textSize = 11.5f
                includeFontPadding = false
                setTextColor(if (enabled) foreground else muted)
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(title, LinearLayout.LayoutParams(0, -1, 1f))
            val toggle = Switch(context).apply {
                isChecked = checked
                isEnabled = enabled
                showText = false
                minWidth = dp(40)
                minimumWidth = dp(40)
                minimumHeight = dp(25)
                scaleX = 0.82f
                scaleY = 0.82f
                thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                trackTintList = android.content.res.ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(purple, if (light) Color.rgb(205, 201, 211) else Color.rgb(91, 85, 101))
                )
            }
            row.addView(toggle, LinearLayout.LayoutParams(dp(44), dp(30)))
            toggle.contentDescription = label
            val changeListener = android.widget.CompoundButton.OnCheckedChangeListener { _, value -> onChange(value, toggle) }
            toggle.tag = changeListener
            toggle.setOnCheckedChangeListener(changeListener)
            row.alpha = if (enabled) 1f else 0.55f
            panel.addView(row, LinearLayout.LayoutParams(-1, dp(30)))
        }

        fun restoreToggle(toggle: Switch, checked: Boolean) {
            val listener = toggle.tag as? android.widget.CompoundButton.OnCheckedChangeListener
            toggle.setOnCheckedChangeListener(null)
            toggle.isChecked = checked
            toggle.setOnCheckedChangeListener(listener)
        }

        fun applyPrivacySetting(toggle: Switch, transform: (com.nova.browser.data.BrowserSettings) -> com.nova.browser.data.BrowserSettings) {
            val before = settings.read()
            val after = runCatching { settings.update(transform) }.getOrElse {
                restoreToggle(toggle, !toggle.isChecked)
                Toast.makeText(context, "Setting could not be saved. Try again.", Toast.LENGTH_LONG).show()
                return
            }
            if (after != before && !actions.restartLiveSessionsForPrivacyChange { settings.update { before } }) {
                val previousValue = when {
                    after.trackingProtection != before.trackingProtection -> before.trackingProtection
                    after.dataSaver != before.dataSaver -> before.dataSaver
                    after.fingerprintingProtection != before.fingerprintingProtection -> before.fingerprintingProtection
                    after.secureDnsEnabled != before.secureDnsEnabled -> before.secureDnsEnabled
                    else -> before.oneVpnEnabled
                }
                restoreToggle(toggle, previousValue)
                Toast.makeText(context, "Privacy setting was rolled back. Please retry.", Toast.LENGTH_LONG).show()
            }
        }

        addSetting("Block ads and trackers", initial.trackingProtection) { value, toggle ->
            applyPrivacySetting(toggle) { it.copy(trackingProtection = value) }
        }
        addSetting("Data Saver", initial.dataSaver, enabled = browser.type == EngineType.CEFRIUM) { value, toggle ->
            applyPrivacySetting(toggle) { it.copy(dataSaver = value) }
        }
        addSetting("Reduce fingerprinting", initial.fingerprintingProtection) { value, toggle ->
            applyPrivacySetting(toggle) { it.copy(fingerprintingProtection = value) }
        }
        addSetting("Use Secure DNS", initial.secureDnsEnabled) { value, toggle ->
            applyPrivacySetting(toggle) { it.copy(secureDnsEnabled = value) }
        }
        addSetting("1VPN · Cefrium only", initial.oneVpnEnabled) { value, toggle ->
            applyPrivacySetting(toggle) { it.copy(oneVpnEnabled = value) }
        }
        addSetting("Desktop site", desktopMode) { value, _ ->
            actions.setDesktopMode(value)
            browser.setDesktopMode(value)
            Toast.makeText(context, if (value) "Desktop site enabled" else "Mobile site enabled", Toast.LENGTH_SHORT).show()
        }

        val divider = View(context).apply { setBackgroundColor(outline) }
        panel.addView(divider, LinearLayout.LayoutParams(-1, dp(1)).apply {
            topMargin = dp(4); bottomMargin = dp(3)
        })
        fun addLink(label: String, action: () -> Unit) {
            val link = TextView(context).apply {
                text = label
                textSize = 11.5f
                includeFontPadding = false
                setTextColor(foreground)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(3), 0, 0, 0)
                isClickable = true
                isFocusable = true
                setOnClickListener { popup.dismiss(); action() }
                val selectable = android.util.TypedValue()
                context.theme.resolveAttribute(android.R.attr.selectableItemBackground, selectable, true)
                background = if (selectable.resourceId != 0) {
                    androidx.core.content.ContextCompat.getDrawable(context, selectable.resourceId)
                } else null
            }
            panel.addView(link, LinearLayout.LayoutParams(-1, dp(27)))
        }
        addLink("Nova Firewall") { actions.showFirewallSettings() }
        addLink("AI Assistant") { actions.showAiAssistant() }
        if (browser is CefriumBrowserEngine && tabManager.active()?.mode == TabMode.NORMAL) {
            addLink("Site privacy settings") { actions.showSitePrivacySettings() }
        }
        addLink("Downloads") { actions.showDownloads() }
        addLink("Bookmarks") { actions.showBookmarks() }
        if (tabManager.active()?.mode == TabMode.NORMAL) addLink("Reading list") { actions.showReadingList() }
        addLink("History") { actions.showHistory() }
        addLink("All settings") { actions.showSettings() }
        popup.showAtLocation(context.window.decorView, Gravity.TOP or Gravity.END, dp(12), dp(66))
    }
}
