package com.nova.browser

import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.mozilla.geckoview.GeckoView

/**
 * Builds the isolated-mode toolbar and GeckoView host without owning navigation or engine state.
 * All actions are supplied by IsolatedGeckoActivity so Private/Guest lifecycle stays centralized.
 */
internal class IsolatedGeckoToolbarUi(
    private val host: IsolatedGeckoActivity,
    private val guest: Boolean,
    private val onBack: () -> Unit,
    private val onReload: () -> Unit,
    private val onFind: () -> Unit,
    private val onNavigate: (String) -> Unit,
    private val onOpenAgent: () -> Unit
) {
    data class Layout(
        val root: LinearLayout,
        val address: EditText,
        val status: TextView,
        val web: GeckoView
    )

    fun build(): Layout {
        val root = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        val bar = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun button(label: String, click: () -> Unit) = Button(host).apply {
            text = label
            isAllCaps = false
            setOnClickListener { click() }
        }
        bar.addView(button("‹") { onBack() })
        bar.addView(button("↻") { onReload() })
        bar.addView(button("Find") { onFind() })
        val address = EditText(host).apply {
            hint = "Search or enter address"
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_GO) {
                    onNavigate(text.toString())
                    true
                } else false
            }
        }
        bar.addView(address, LinearLayout.LayoutParams(0, 48, 1f))
        bar.addView(button("Go") { onNavigate(address.text.toString()) })
        bar.addView(button("AI") { onOpenAgent() })
        val status = TextView(host).apply {
            setTextColor(Color.LTGRAY)
            textSize = 12f
            text = if (guest) "Guest · Starting Tor" else "Private · Direct"
        }
        val web = GeckoView(host)
        root.addView(bar)
        root.addView(status)
        root.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        return Layout(root, address, status, web)
    }
}
