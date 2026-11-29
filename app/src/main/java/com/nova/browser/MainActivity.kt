package com.nova.browser

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.nova.browser.data.NavigationHistoryRepository
import com.nova.browser.engine.EngineType
import com.nova.browser.engine.GeckoBrowserEngine
import com.nova.browser.engine.NovaCore
import java.net.URLEncoder

class MainActivity : Activity() {
    private lateinit var browser: GeckoBrowserEngine
    private lateinit var history: NavigationHistoryRepository
    private lateinit var address: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        history = NavigationHistoryRepository(this)
        window.statusBarColor = Color.rgb(16, 16, 16)
        window.navigationBarColor = Color.BLACK
        buildBrowserUi()
        navigate("https://www.google.com")
    }

    private fun buildBrowserUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(16, 16, 16))
        }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(6, 6, 6, 6)
        }
        fun button(label: String, action: () -> Unit) = Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { action() }
        }
        controls.addView(button("‹") { browser.goBack() })
        controls.addView(button("›") { browser.goForward() })
        address = EditText(this).apply {
            hint = "Search or enter address"
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            setBackgroundColor(Color.rgb(42, 42, 42))
            imeOptions = EditorInfo.IME_ACTION_GO
            setPadding(12, 0, 12, 0)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) {
                    navigate(text.toString())
                    true
                } else false
            }
        }
        controls.addView(address, LinearLayout.LayoutParams(0, dp(48), 1f))
        controls.addView(button("Go") { navigate(address.text.toString()) })
        controls.addView(button("↻") { browser.reload() })
        root.addView(controls)
        root.addView(TextView(this).apply {
            text = "Nova • Gecko engine"
            setTextColor(Color.LTGRAY)
            textSize = 11f
            setPadding(12, 0, 12, 6)
        })
        browser = GeckoBrowserEngine(this)
        root.addView(browser.view, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)
    }

    private fun navigate(input: String) {
        val value = input.trim()
        if (value.isEmpty()) return
        val resolved = NovaCore.resolveNavigation(value)
        val target = when {
            resolved == null -> return
            resolved.startsWith("SEARCH:") ->
                "https://www.google.com/search?q=" + URLEncoder.encode(resolved.removePrefix("SEARCH:"), "UTF-8")
            else -> resolved
        }
        address.setText(target)
        browser.loadUrl(target)
        history.record(target, target, EngineType.GECKO)
    }

    @Deprecated("Use the browser toolbar navigation controls")
    override fun onBackPressed() {
        if (::browser.isInitialized) browser.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        if (::browser.isInitialized) browser.close()
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
