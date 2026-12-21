package com.nova.browser

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.nova.browser.data.FirewallRuleAction
import com.nova.browser.data.FirewallRuleRepository
import com.nova.browser.engine.BrowserFirewallRuntimeState
import com.nova.browser.ui.theme.BrowserUiPalette

/** A compact manager for Nova's browser-scoped domain firewall. */
class NovaFirewallActivity : Activity() {
    private val rules by lazy { FirewallRuleRepository(this) }
    private lateinit var rulesContainer: LinearLayout
    private lateinit var countLabel: TextView
    private lateinit var firewallSwitch: Switch
    private lateinit var firewallSwitchListener: CompoundButton.OnCheckedChangeListener
    private val palette = BrowserUiPalette.dark()
    private val page = palette.page
    private val surface = palette.surface
    private val foreground = Color.rgb(235, 229, 242)
    private val muted = palette.muted
    private val accent = palette.accent

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BrowserFirewallRuntimeState.initialize(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(page)
            setPadding(dp(16), dp(18), dp(16), dp(18))
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply {
            text = "‹"
            textSize = 34f
            setTextColor(this@NovaFirewallActivity.foreground)
            setPadding(dp(4), 0, dp(14), 0)
            setOnClickListener { finish() }
            contentDescription = "Back"
        })
        header.addView(TextView(this).apply {
            text = "Nova Firewall"
            textSize = 23f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(this@NovaFirewallActivity.foreground)
        })
        root.addView(header, LinearLayout.LayoutParams(-1, dp(52)))
        root.addView(TextView(this).apply {
            text = "Control the domains your browser is allowed to contact. Rules stay on this device."
            textSize = 13f
            setTextColor(muted)
            setPadding(0, dp(4), 0, dp(14))
        })

        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val controlCard = card()
        firewallSwitchListener = CompoundButton.OnCheckedChangeListener { button, checked ->
            if (!BrowserFirewallRuntimeState.setEnabled(this@NovaFirewallActivity, checked)) {
                button.setOnCheckedChangeListener(null)
                button.isChecked = !checked
                button.setOnCheckedChangeListener(firewallSwitchListener)
                Toast.makeText(this@NovaFirewallActivity, "Firewall setting could not be saved", Toast.LENGTH_LONG).show()
            }
        }
        firewallSwitch = Switch(this).apply {
            text = "Enable Nova Firewall"
            textSize = 16f
            setTextColor(this@NovaFirewallActivity.foreground)
            isChecked = BrowserFirewallRuntimeState.isEnabled()
            setOnCheckedChangeListener(firewallSwitchListener)
        }
        controlCard.addView(firewallSwitch)
        controlCard.addView(TextView(this).apply {
            text = "Browser traffic only — other apps on your phone are not filtered. This is a local request firewall, not an IP-hiding VPN."
            textSize = 12f
            setTextColor(muted)
            setPadding(0, dp(8), 0, 0)
        })
        content.addView(controlCard)

        val statsCard = card()
        countLabel = TextView(this).apply {
            textSize = 14f
            setTextColor(this@NovaFirewallActivity.foreground)
        }
        statsCard.addView(countLabel)
        statsCard.addView(TextView(this).apply {
            text = "Counts custom domain-rule blocks recorded by Nova across its browser processes. Built-in ad/tracker-list blocks are counted separately."
            textSize = 11f
            setTextColor(muted)
            setPadding(0, dp(5), 0, 0)
        })
        content.addView(statsCard)

        val ruleCard = card()
        ruleCard.addView(TextView(this).apply {
            text = "DOMAIN RULES"
            textSize = 11f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(muted)
            setPadding(0, 0, 0, dp(8))
        })
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        actions.addView(Button(this).apply {
            text = "Block domain"
            isAllCaps = false
            setOnClickListener { promptRule(FirewallRuleAction.BLOCK) }
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(5) })
        actions.addView(Button(this).apply {
            text = "Allow exception"
            isAllCaps = false
            setOnClickListener { promptRule(FirewallRuleAction.ALLOW) }
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(5) })
        ruleCard.addView(actions)
        rulesContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, 0) }
        ruleCard.addView(rulesContainer)
        content.addView(ruleCard)

        val note = card()
        note.addView(TextView(this).apply {
            text = "ENGINE COVERAGE"
            textSize = 11f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(muted)
        })
        note.addView(TextView(this).apply {
            text = "Cefrium: custom rules filter top-level and HTTP(S) subresource requests. GeckoView (including Private and Guest): custom rules filter top-level navigation and HTTP(S) subresources through Nova's built-in blocking request extension. If that extension cannot initialise, subresource requests are denied."
            textSize = 12f
            setTextColor(this@NovaFirewallActivity.foreground)
            setPadding(0, dp(7), 0, 0)
        })
        content.addView(note)
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        refreshRules()
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = GradientDrawable().apply { setColor(surface); cornerRadius = dp(15).toFloat() }
        val params = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
        layoutParams = params
    }

    private fun promptRule(action: FirewallRuleAction) {
        val input = EditText(this).apply {
            hint = "example.com"
            setSingleLine(true)
            setTextColor(this@NovaFirewallActivity.foreground)
            setHintTextColor(muted)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (action == FirewallRuleAction.BLOCK) "Block a domain" else "Allow a domain")
            .setMessage("Enter a hostname only — no scheme, port, path or wildcard. The rule includes subdomains.")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val host = FirewallRuleRepository.normalizeDomain(input.text.toString())
                when {
                    host == null -> Toast.makeText(this, "Enter a valid hostname", Toast.LENGTH_LONG).show()
                    !rules.addRule(host, action) -> Toast.makeText(this, "Could not save rule (maximum 250 rules)", Toast.LENGTH_LONG).show()
                    else -> { refreshRules(); Toast.makeText(this, "${action.name} rule saved", Toast.LENGTH_SHORT).show() }
                }
            }
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(ColorDrawable(surface))
            input.setTextColor(foreground)
            input.setHintTextColor(muted)
        }
        dialog.show()
    }

    private fun refreshRules() {
        if (!::rulesContainer.isInitialized) return
        rulesContainer.removeAllViews()
        val current = rules.rules(forceRefresh = true)
        if (rules.hasReadFailure()) {
            rulesContainer.addView(TextView(this).apply {
                text = "Saved firewall rules could not be read. Nova is retaining the last known rules in memory; do not edit or clear rules until storage recovers."
                textSize = 12f
                setTextColor(Color.rgb(255, 190, 120))
                setPadding(0, dp(8), 0, dp(4))
            })
        } else if (current.isEmpty()) {
            rulesContainer.addView(TextView(this).apply {
                text = "No custom domain rules yet."
                textSize = 13f
                setTextColor(muted)
                setPadding(0, dp(8), 0, dp(4))
            })
        }
        current.forEach { rule ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val label = TextView(this).apply {
                text = "${rule.action.name}  ${rule.host}"
                textSize = 13f
                setTextColor(if (rule.action == FirewallRuleAction.BLOCK) Color.rgb(255, 151, 151) else accent)
                setPadding(0, dp(8), dp(8), dp(8))
            }
            row.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(TextView(this).apply {
                text = "Remove"
                textSize = 12f
                setTextColor(muted)
                setPadding(dp(10), dp(10), dp(4), dp(10))
                setOnClickListener {
                    if (rules.removeRule(rule.host)) refreshRules()
                    else Toast.makeText(this@NovaFirewallActivity, "Could not remove rule", Toast.LENGTH_SHORT).show()
                }
            })
            rulesContainer.addView(row)
        }
        countLabel.text = "${current.size} custom rules · ${BrowserFirewallRuntimeState.customRuleBlockCount(this)} blocks across Nova processes"
        if (::firewallSwitch.isInitialized) firewallSwitch.isChecked = BrowserFirewallRuntimeState.isEnabled()
    }

    override fun onResume() {
        super.onResume()
        if (::rulesContainer.isInitialized) refreshRules()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
