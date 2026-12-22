package com.nova.browser.ui.settings

import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.nova.browser.BuildConfig
import com.nova.browser.MainActivity
import com.nova.browser.NOVA_HOME_URL
import com.nova.browser.NovaSettingsHub
import com.nova.browser.data.FirewallRuleAction
import com.nova.browser.data.FirewallRuleRepository
import com.nova.browser.data.SearchProvider
import com.nova.browser.discardEngineAfterFailedActivation
import com.nova.browser.engine.BrowserFirewallRuntimeState
import com.nova.browser.engine.CefriumBrowserEngine
import com.nova.browser.engine.TabMode
import com.nova.browser.navigate
import com.nova.browser.openPasswordVault
import com.nova.browser.selectTab
import com.nova.browser.showAiKeyManager
import com.nova.browser.showNovaAccount
import com.nova.browser.showOfflinePages
import com.nova.browser.showTabs
import com.nova.browser.updateCompactTabStrip
import java.net.URI

    internal fun MainActivity.showFirewallSettings() {
        val activity = this
        BrowserFirewallRuntimeState.initialize(this)
        val initialFirewallEnabled = BrowserFirewallRuntimeState.isEnabled()
        val repository = FirewallRuleRepository(this)
        val enabled = CheckBox(this).apply {
            text = "Enable Nova Firewall"
            isChecked = initialFirewallEnabled
            textSize = 15f
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val description = TextView(this).apply {
            text = "Nova Firewall controls requests made by the browser. It does not filter traffic from other apps or create an Android-wide VPN. Domain rules apply to the selected host and its subdomains; the most specific rule wins."
            textSize = 12f
            setPadding(dp(8), dp(2), dp(8), dp(10))
        }
        val rulesPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun renderRules() {
            rulesPanel.removeAllViews()
            val rules = repository.rules(forceRefresh = true)
            if (repository.hasReadFailure()) {
                rulesPanel.addView(TextView(this).apply {
                    text = "Saved firewall rules could not be read. Nova is retaining the last known rules in memory; avoid editing rules until storage recovers."
                    textSize = 12f
                    setTextColor(android.graphics.Color.RED)
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                })
            } else if (rules.isEmpty()) {
                rulesPanel.addView(TextView(this).apply {
                    text = "No custom domain rules yet."
                    textSize = 13f
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                })
            }
            rules.forEach { rule ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(5), dp(4), dp(5))
                }
                val title = TextView(this).apply {
                    text = "${rule.action.name}  ${rule.host}"
                    textSize = 13f
                }
                row.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
                val remove = TextView(this).apply {
                    text = "Remove"
                    textSize = 12f
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    setOnClickListener {
                        if (repository.removeRule(rule.host)) renderRules()
                        else Toast.makeText(activity, "Could not remove this firewall rule", Toast.LENGTH_SHORT).show()
                    }
                }
                row.addView(remove)
                rulesPanel.addView(row)
            }
        }
        fun promptRule(action: FirewallRuleAction) {
            val input = EditText(this).apply {
                hint = "example.com"
                setSingleLine(true)
                setPadding(dp(18), dp(12), dp(18), dp(12))
            }
            AlertDialog.Builder(this)
                .setTitle(if (action == FirewallRuleAction.BLOCK) "Block a domain" else "Allow a domain")
                .setMessage("Enter a hostname only. Do not include https://, a path, or a port.")
                .setView(input)
                .setPositiveButton("Save") { _, _ ->
                    val host = FirewallRuleRepository.normalizeDomain(input.text.toString())
                    if (host == null) {
                        Toast.makeText(this, "Enter a valid domain name", Toast.LENGTH_LONG).show()
                    } else if (!repository.addRule(host, action)) {
                        Toast.makeText(this, "Could not save the rule (maximum 250 rules)", Toast.LENGTH_LONG).show()
                    } else {
                        renderRules()
                        Toast.makeText(this, "${action.name} rule saved for $host", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        actions.addView(Button(this).apply {
            text = "Block domain"
            isAllCaps = false
            setOnClickListener { promptRule(FirewallRuleAction.BLOCK) }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(Button(this).apply {
            text = "Allow exception"
            isAllCaps = false
            setOnClickListener { promptRule(FirewallRuleAction.ALLOW) }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(6), dp(14), dp(6))
            addView(enabled)
            addView(description)
            addView(TextView(activity).apply {
                text = "CUSTOM DOMAIN RULES"
                textSize = 11f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(dp(8), dp(8), dp(8), dp(4))
            })
            addView(actions)
            addView(rulesPanel)
            addView(TextView(activity).apply {
                text = "Coverage: Cefrium filters top-level and HTTP(S) subresource requests. GeckoView (including Private and Guest) uses a built-in blocking request extension for HTTP(S) subresources plus native top-level navigation checks. If the Gecko request bridge cannot initialise, subresource requests are denied."
                textSize = 11f
                setPadding(dp(8), dp(12), dp(8), dp(8))
            })
        }
        renderRules()
        val scroll = ScrollView(this).apply { addView(content) }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Nova Firewall")
            .setView(scroll)
            .setPositiveButton("Save", null)
            .setNegativeButton("Close", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (enabled.isChecked != initialFirewallEnabled &&
                    !BrowserFirewallRuntimeState.setEnabled(this, enabled.isChecked)) {
                    Toast.makeText(this, "Firewall setting could not be saved", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                Toast.makeText(this, if (enabled.isChecked) "Nova Firewall enabled" else "Nova Firewall disabled", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    internal fun MainActivity.showSitePrivacySettings() {
        val activity = this
        val host = runCatching { URI(currentUrl).host?.lowercase()?.trimEnd('.') }.getOrNull()
        if (host.isNullOrBlank() || host == "localhost" || !host.contains('.')) {
            Toast.makeText(this, "Open a normal website before changing site privacy settings", Toast.LENGTH_LONG).show()
            return
        }
        if (tabManager.active()?.mode != TabMode.NORMAL || browser !is CefriumBrowserEngine) {
            Toast.makeText(this, "Per-site controls are currently supported on normal Cefrium tabs", Toast.LENGTH_LONG).show()
            return
        }
        val defaults = settings.read()
        val site = com.nova.browser.data.SiteProtectionRepository(this).read(
            host, defaults.trackingProtection, true
        )
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        box.addView(TextView(this).apply {
            text = "These controls apply to $host in normal Cefrium tabs. Other sites keep their own settings."
            setTextColor(Color.LTGRAY); textSize = 13f
        })
        val javascript = CheckBox(this).apply {
            text = "Allow JavaScript on this site"
            setTextColor(Color.WHITE); isChecked = site.javascriptEnabled
        }
        val trackers = CheckBox(this).apply {
            text = "Block ads and trackers on this site"
            setTextColor(Color.WHITE); isChecked = site.trackingProtectionEnabled
        }
        box.addView(javascript); box.addView(trackers)
        AlertDialog.Builder(this).setTitle("Site privacy · $host").setView(box)
            .setPositiveButton("Save") { _, _ ->
                com.nova.browser.data.SiteProtectionRepository(this).save(host, javascript.isChecked, trackers.isChecked)
                (browser as? CefriumBrowserEngine)?.reload()
                Toast.makeText(this, "Site privacy settings saved for $host", Toast.LENGTH_SHORT).show()
            }.setNegativeButton("Cancel", null).show()
    }

    internal fun MainActivity.showSettings() {
        val activity = this
        NovaSettingsHub(this) { action: String ->
            when (action) {
                "home" -> navigate(settings.read().homePage)
                "default_browser" -> openDefaultBrowserSettings()
                "appearance" -> showAppearanceSettings()
                "search" -> chooseSearchProvider()
                "protection" -> showProtectionSettings()
                "site_privacy" -> showSitePrivacySettings()
                "vault" -> openPasswordVault()
                "tabs" -> showTabs()
                "compact_tab_selector" -> showCompactTabSelectorSettings()
                "downloads" -> showDownloads()
                "ai" -> showAiAssistant()
                "api_keys" -> showAiKeyManager()
                "account" -> showNovaAccount()
                "history" -> showHistory()
                "bookmarks" -> showBookmarks()
                "reading_list" -> showReadingList()
                "offline" -> showOfflinePages()
                "about" -> showAboutNova()
            }
        }.show()
    }

    internal fun MainActivity.showCompactTabSelectorSettings() {
        val activity = this
        val purple = Color.rgb(155, 134, 200)
        // AlertDialog follows the Android system theme, not the start-page theme.
        val isLight = !resources.configuration.isNightModeActive
        val foreground = if (isLight) Color.rgb(44, 39, 52) else Color.rgb(239, 235, 246)
        val secondary = if (isLight) Color.rgb(105, 98, 116) else Color.rgb(183, 175, 196)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
        }
        val labels = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        labels.addView(TextView(this).apply {
            text = "Compact tab selector"
            textSize = 16f
            setTextColor(foreground)
        })
        labels.addView(TextView(this).apply {
            text = "Show tabs above the address bar"
            textSize = 12f
            setTextColor(secondary)
        })
        row.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val toggle = Switch(this).apply {
            isChecked = settings.read().compactTabSelectorEnabled
            contentDescription = "Compact tab selector"
            thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            trackTintList = android.content.res.ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(purple, if (isLight) Color.rgb(205, 201, 211) else Color.rgb(91, 85, 101))
            )
        }
        row.addView(toggle, LinearLayout.LayoutParams(dp(52), dp(48)))
        row.setOnClickListener { toggle.isChecked = !toggle.isChecked }
        AlertDialog.Builder(this)
            .setTitle("Tab layout")
            .setView(row)
            .setPositiveButton("Done") { _, _ ->
                settings.update { it.copy(compactTabSelectorEnabled = toggle.isChecked) }
                updateCompactTabStrip()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    internal fun MainActivity.showAppearanceSettings() {
        val activity = this
        val themes = listOf(
            com.nova.browser.data.HomePageTheme.KALI_DRAGON,
            com.nova.browser.data.HomePageTheme.LIGHT
        )
        val current = settings.read()
        val selector = Spinner(this).apply {
            adapter = ArrayAdapter(
                activity,
                android.R.layout.simple_spinner_dropdown_item,
                themes.map { it.label }
            )
            setSelection(themes.indexOf(current.homePageTheme).coerceAtLeast(0))
        }
        AlertDialog.Builder(this)
            .setTitle("New tab appearance")
            .setMessage("Choose the appearance used by Nova's start page.")
            .setView(selector)
            .setPositiveButton("Save") { _, _ ->
                val selected = themes.getOrElse(selector.selectedItemPosition) { current.homePageTheme }
                runCatching { settings.update { it.copy(homePageTheme = selected) } }
                    .onSuccess {
                        if (currentUrl == NOVA_HOME_URL) navigate(NOVA_HOME_URL)
                        Toast.makeText(this, "New tab appearance saved", Toast.LENGTH_SHORT).show()
                    }
                    .onFailure {
                        Toast.makeText(this, "Appearance could not be saved", Toast.LENGTH_LONG).show()
                    }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    internal fun MainActivity.openDefaultBrowserSettings() {
        val activity = this
        runCatching {
            startActivity(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        }.onFailure {
            Toast.makeText(this, "Default-app settings are unavailable on this device", Toast.LENGTH_LONG).show()
        }
    }

    internal fun MainActivity.showAboutNova() {
        val activity = this
        AlertDialog.Builder(this)
            .setTitle("About Nova")
            .setMessage("Nova Browser\nVersion ${BuildConfig.VERSION_NAME}\n\nA privacy-focused browser with separate Normal, Private and Guest browsing modes.")
            .setPositiveButton("Done", null)
            .show()
    }

    internal fun MainActivity.showProtectionSettings() {
        val activity = this
        val current = settings.read()
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_NO
        val page = if (night) Color.rgb(16, 17, 24) else Color.rgb(247, 248, 252)
        val surface = if (night) Color.rgb(27, 29, 40) else Color.WHITE
        val primaryText = if (night) Color.rgb(245, 246, 252) else Color.rgb(27, 29, 42)
        val secondaryText = if (night) Color.WHITE else Color.rgb(105, 111, 130)
        val outline = if (night) Color.rgb(55, 58, 75) else Color.rgb(226, 229, 238)
        val accent = Color.rgb(155, 134, 200)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(18))
            setBackgroundColor(page)
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setPadding(0, 0, 0, dp(4))
            addView(root)
        }
        root.addView(TextView(this).apply {
            text = "Protection and connection"
            textSize = 22f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(primaryText)
            setPadding(dp(2), dp(2), dp(2), dp(3))
        })
        root.addView(TextView(this).apply {
            text = "Control browser privacy, DNS, data use and proxy routing."
            textSize = 13f
            setTextColor(secondaryText)
            setPadding(dp(2), 0, dp(2), dp(16))
        })

        fun section(title: String, description: String, content: LinearLayout.() -> Unit) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(surface)
                    cornerRadius = dp(18).toFloat()
                    setStroke(dp(1), outline)
                }
                setPadding(dp(16), dp(14), dp(16), dp(12))
            }
            card.addView(TextView(this).apply {
                text = title
                textSize = 15f
                includeFontPadding = false
                gravity = android.view.Gravity.START
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(primaryText)
            })
            card.addView(TextView(this).apply {
                text = description
                textSize = 12f
                includeFontPadding = false
                gravity = android.view.Gravity.START
                setTextColor(secondaryText)
                setPadding(0, dp(5), 0, dp(12))
            })
            card.content()
            val params = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
            root.addView(card, params)
        }

        fun field(label: String, value: String, hint: String, uri: Boolean = false): EditText {
            val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            wrap.addView(TextView(this).apply {
                text = label
                textSize = 12f
                includeFontPadding = false
                gravity = android.view.Gravity.START
                setTextColor(secondaryText)
                setPadding(dp(2), dp(4), 0, dp(6))
            })
            val edit = EditText(this).apply {
                this.hint = hint
                setText(value)
                textSize = 14f
                includeFontPadding = false
                gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
                setTextColor(primaryText)
                setHintTextColor(secondaryText)
                setSingleLine(true)
                inputType = if (uri) android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
                    else android.text.InputType.TYPE_CLASS_TEXT
                setPadding(dp(12), dp(9), dp(12), dp(9))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(if (night) Color.rgb(20, 22, 31) else Color.rgb(250, 250, 253))
                    cornerRadius = dp(11).toFloat()
                    setStroke(dp(1), outline)
                }
            }
            wrap.addView(edit, LinearLayout.LayoutParams(-1, -2))
            return edit.also { it.tag = wrap }
        }

        fun addField(container: LinearLayout, edit: EditText) {
            val wrapper = edit.tag as? LinearLayout ?: return
            container.addView(wrapper, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }

        fun selector(label: String, entries: List<String>, selected: Int): Spinner {
            val wrapper = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            wrapper.addView(TextView(this).apply {
                text = label
                textSize = 12f
                includeFontPadding = false
                gravity = android.view.Gravity.START
                setTextColor(secondaryText)
                setPadding(dp(2), dp(4), 0, dp(6))
            })
            val themedAdapter = object : ArrayAdapter<String>(
                activity, android.R.layout.simple_spinner_item, entries
            ) {
                init { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

                override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup): android.view.View {
                    return (super.getView(position, convertView, parent) as TextView).apply {
                        setTextColor(primaryText)
                        textSize = 14f
                        gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
                        setPadding(dp(8), dp(8), dp(8), dp(8))
                    }
                }

                override fun getDropDownView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup): android.view.View {
                    return (super.getDropDownView(position, convertView, parent) as TextView).apply {
                        setTextColor(primaryText)
                        textSize = 14f
                        gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        setBackgroundColor(surface)
                    }
                }
            }
            val spinner = Spinner(this).apply {
                adapter = themedAdapter
                setSelection(selected.coerceIn(0, (entries.size - 1).coerceAtLeast(0)))
                backgroundTintList = android.content.res.ColorStateList.valueOf(accent)
            }
            wrapper.addView(spinner)
            spinner.tag = wrapper
            return spinner
        }

        fun addSelector(container: LinearLayout, spinner: Spinner) {
            val wrapper = spinner.tag as? LinearLayout ?: return
            container.addView(wrapper, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }

        fun toggle(container: LinearLayout, label: String, detail: String, checked: Boolean): CheckBox {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(5), 0, dp(7))
            }
            val check = CheckBox(this).apply {
                text = label
                textSize = 14f
                includeFontPadding = false
                gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
                setTextColor(primaryText)
                isChecked = checked
                minHeight = dp(44)
                buttonTintList = android.content.res.ColorStateList.valueOf(accent)
                setPadding(0, 0, 0, 0)
            }
            row.addView(check)
            row.addView(TextView(this).apply {
                text = detail
                textSize = 11f
                includeFontPadding = false
                gravity = android.view.Gravity.START
                setTextColor(secondaryText)
                // Match the checkbox label's real text start, including its platform button drawable.
                setPadding(check.compoundPaddingLeft, 0, dp(4), 0)
            })
            container.addView(row, LinearLayout.LayoutParams(-1, -2))
            return check
        }

        var dataSaver = CheckBox(this)
        var oneVpn = CheckBox(this)
        val dataSaverStatsRepo = com.nova.browser.engine.DataSaverStatsRepository(this)
        val dataSaverSummary = TextView(this).apply {
            textSize = 12f
            setTextColor(secondaryText)
            setPadding(dp(4), 0, dp(4), dp(8))
        }
        fun refreshDataSaverSummary() {
            val s = dataSaverStatsRepo.snapshot()
            dataSaverSummary.text = "Data Saver stats (Cefrium Normal): " +
                "Session ${formatBytes(s.sessionReceivedBytes)} received, ${s.sessionBlockedRequests} blocked · " +
                "Total ${formatBytes(s.totalReceivedBytes)} received, ${s.totalBlockedRequests} blocked"
        }
        refreshDataSaverSummary()
        section("Performance & connection", "Control data use and the optional proxy for regular browsing.") {
            dataSaver = toggle(this, "Data Saver", "Blocks images, media and prefetches in normal Cefrium tabs.", current.dataSaver)
            addView(dataSaverSummary)
            val resetDataSaverButton = Button(activity).apply {
                text = "Reset Data Saver counters"
                isAllCaps = false
            }
            resetDataSaverButton.setOnClickListener {
                resetDataSaverButton.isEnabled = false
                resetDataSaverButton.text = "Saving Data Saver reset…"
                dataSaverStatsRepo.reset { persisted ->
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            resetDataSaverButton.isEnabled = true
                            resetDataSaverButton.text = "Reset Data Saver counters"
                            refreshDataSaverSummary()
                            val message = if (persisted) {
                                "Data Saver counters reset"
                            } else {
                                "Counters cleared for this session, but Nova could not save the reset."
                            }
                            Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
                        }
                    }
                }
                Toast.makeText(activity, "Saving Data Saver reset…", Toast.LENGTH_SHORT).show()
                refreshDataSaverSummary()
            }
            addView(resetDataSaverButton)
            oneVpn = toggle(this, "1VPN browser proxy", "Routes normal tabs through 1VPN in both Cefrium and GeckoView.", current.oneVpnEnabled)
        }

        var trackingProtection = CheckBox(this)
        var globalPrivacyControl = CheckBox(this)
        var fingerprintingProtection = CheckBox(this)
        var secureDns = CheckBox(this)
        var strictDns = CheckBox(this)
        val dnsProviders = listOf(
            "Cloudflare" to "https://cloudflare-dns.com/dns-query",
            "Google Public DNS" to "https://dns.google/dns-query",
            "Quad9" to "https://dns.quad9.net/dns-query",
            "AdGuard DNS" to "https://dns.adguard-dns.com/dns-query",
            "Mullvad DNS" to "https://dns.mullvad.net/dns-query",
            "Control D" to "https://freedns.controld.com/p0"
        )
        val customDnsIndex = dnsProviders.size
        val selectedDnsIndex = dnsProviders.indexOfFirst { it.second == current.secureDnsUrl }
            .let { if (it >= 0) it else customDnsIndex }
        val dnsProvider = selector("DNS provider", dnsProviders.map { it.first } + "Custom", selectedDnsIndex)
        val resolver = field("Custom DNS URL", if (selectedDnsIndex == customDnsIndex) current.secureDnsUrl else "", "https://example.com/dns-query", true)
        (resolver.tag as? LinearLayout)?.visibility = if (selectedDnsIndex == customDnsIndex) View.VISIBLE else View.GONE
        dnsProvider.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                (resolver.tag as? LinearLayout)?.visibility = if (position == customDnsIndex) View.VISIBLE else View.GONE
            }
        }
        section("Privacy & protection", "Protection is applied by the browser engine where supported.") {
            trackingProtection = toggle(this, "Block ads and trackers", "Uses GeckoView protection and Cefrium filter lists.", current.trackingProtection)
            globalPrivacyControl = toggle(this, "Send Global Privacy Control", "Exposes the preference to supported page scripts; a Sec-GPC request header is not added to every request.", current.globalPrivacyControl)
            fingerprintingProtection = toggle(this, "Reduce fingerprinting", "Best-effort reduction of common JavaScript fingerprinting signals in Cefrium.", current.fingerprintingProtection)
            secureDns = toggle(this, "Use Secure DNS", "Resolve DNS through an encrypted HTTPS resolver.", current.secureDnsEnabled)
            strictDns = toggle(this, "Strict DNS mode", "Do not fall back to the system resolver if the custom resolver fails.", current.secureDnsStrict)
            addSelector(this, dnsProvider)
            addField(this, resolver)
            addView(TextView(activity).apply {
                text = "Choose a provider or select Custom to enter your own HTTPS DNS resolver. Strict mode will not fall back to your system DNS if the selected resolver fails."
                textSize = 11f
                includeFontPadding = false
                gravity = android.view.Gravity.START
                setTextColor(secondaryText)
                setPadding(dp(2), dp(2), dp(2), dp(6))
            })
        }

        section("Mode & protection notes", "Know which network route each browsing mode uses.") {
            addView(TextView(activity).apply {
                text = "• Normal tabs use Cefrium by default. 1VPN is available only on Cefrium and uses its authenticated HTTPS proxy. GeckoView normal tabs use a direct connection.\n\n• Private tabs use isolated GeckoView with a direct connection and do not use Tor or 1VPN.\n\n• Guest mode uses isolated GeckoView + Tor. If Tor is unavailable, Guest mode must not silently fall back to a direct connection.\n\n• 1VPN is browser-only and does not protect other apps on your phone."
                textSize = 12f
                includeFontPadding = false
                gravity = android.view.Gravity.START
                setTextColor(secondaryText)
                setLineSpacing(dp(3).toFloat(), 1f)
            })
        }

        val dialogTitle = TextView(this).apply {
            text = "Privacy & protection"
            textSize = 20f
            includeFontPadding = false
            gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(primaryText)
            setPadding(dp(24), dp(20), dp(24), dp(12))
            setBackgroundColor(surface)
        }
        val dialog = AlertDialog.Builder(this)
            .setCustomTitle(dialogTitle)
            .setView(scroll)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply {
                setTextColor(primaryText)
                setOnClickListener {
                    val selectedDnsIndex = dnsProvider.selectedItemPosition
                    val dnsUrl = if (selectedDnsIndex in dnsProviders.indices) {
                        dnsProviders[selectedDnsIndex].second
                    } else {
                        resolver.text.toString().trim()
                    }
                    val validDns = runCatching {
                        URI(dnsUrl).let { it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null }
                    }.getOrDefault(false)
                    if (!validDns) {
                        resolver.error = "Enter a valid HTTPS DNS resolver URL"
                        resolver.requestFocus()
                        return@setOnClickListener
                    }
                    val next = settings.update { it.copy(
                        dataSaver = dataSaver.isChecked,
                        oneVpnEnabled = oneVpn.isChecked,
                        trackingProtection = trackingProtection.isChecked,
                        globalPrivacyControl = globalPrivacyControl.isChecked,
                        fingerprintingProtection = fingerprintingProtection.isChecked,
                        secureDnsEnabled = secureDns.isChecked,
                        secureDnsUrl = dnsUrl,
                        secureDnsStrict = strictDns.isChecked
                    ) }
                    val privacyChanged = current.dataSaver != next.dataSaver ||
                        current.trackingProtection != next.trackingProtection ||
                        current.globalPrivacyControl != next.globalPrivacyControl ||
                        current.fingerprintingProtection != next.fingerprintingProtection ||
                        current.secureDnsEnabled != next.secureDnsEnabled || current.secureDnsUrl != next.secureDnsUrl ||
                        current.secureDnsStrict != next.secureDnsStrict || current.oneVpnEnabled != next.oneVpnEnabled
                    if (privacyChanged && !restartLiveSessionsForPrivacyChange { settings.update { current } }) return@setOnClickListener
                    val savedMessage = when {
                        current.dataSaver != next.dataSaver && next.dataSaver -> "Data Saver enabled for Cefrium normal tabs"
                        current.dataSaver != next.dataSaver -> "Data Saver disabled"
                        current.oneVpnEnabled != next.oneVpnEnabled -> if (next.oneVpnEnabled) "1VPN enabled for regular tabs" else "1VPN disabled"
                        current.secureDnsEnabled != next.secureDnsEnabled -> if (next.secureDnsEnabled) "Secure DNS enabled" else "Secure DNS disabled"
                        else -> "Settings saved"
                    }
                    Toast.makeText(activity, savedMessage, Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                }
            }
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(primaryText)
        }
        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(surface))
    }

    internal fun MainActivity.restartLiveSessionsForPrivacyChange(rollbackSettings: () -> Unit): Boolean {
        val activity = this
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

    internal fun MainActivity.chooseSearchProvider() {
        val activity = this
        val providers = SearchProvider.values()
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, providers.map { it.label })
            setSelection(providers.indexOf(settings.read().searchProvider))
        }
        AlertDialog.Builder(this).setTitle("Search provider").setView(spinner)
            .setPositiveButton("Save") { _, _ ->
                val selected = providers[spinner.selectedItemPosition]
                settings.update { it.copy(searchProvider = selected) }
                providerButton.text = selected.label.take(3).uppercase()
                if (currentUrl == NOVA_HOME_URL) navigate(NOVA_HOME_URL)
            }.setNegativeButton("Cancel", null).show()
    }