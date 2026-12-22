package com.nova.browser

import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.Filter.FilterResults
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.nova.browser.ui.settings.chooseSearchProvider

internal fun MainActivity.buildBrowserUi() {
    val lightTheme = settings.read().homePageTheme.name == "LIGHT"
    val pageBackground = if (lightTheme) Color.rgb(245, 246, 248) else Color.rgb(16, 17, 20)
    val surface = if (lightTheme) Color.WHITE else Color.rgb(31, 32, 38)
    val foreground = if (lightTheme) Color.rgb(32, 33, 36) else Color.WHITE
    val muted = if (lightTheme) Color.rgb(104, 112, 125) else Color.LTGRAY
    val purple = Color.rgb(155, 134, 200)
    window.statusBarColor = pageBackground
    window.navigationBarColor = pageBackground
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (lightTheme) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
    }

    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(pageBackground)
    }
    addressBar = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), dp(7), dp(8), dp(4))
        setBackgroundColor(pageBackground)
    }
    val toolbar = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(7), dp(7), dp(7), dp(7))
        setBackgroundColor(pageBackground)
    }
    fun action(parent: LinearLayout, label: String, weight: Float = 1f, accent: Boolean = false, click: () -> Unit): Button = Button(this).apply {
        text = label
        contentDescription = when (label) { "‹" -> "Back"; "›" -> "Forward"; "⌂" -> "Home"; "⋮" -> "More options"; "Go" -> "Search or open address"; else -> if (label.length <= 3) "Choose search engine" else "Open tabs" }
        isAllCaps = false
        textSize = 14f
        setTextColor(if (accent) Color.rgb(32, 16, 48) else foreground)
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(if (accent) purple else surface)
        }
        minHeight = 0
        minimumHeight = 0
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(5), 0, dp(5), 0)
        setOnClickListener { click() }
        parent.addView(this, LinearLayout.LayoutParams(0, dp(46), weight).apply {
            setMargins(dp(3), 0, dp(3), 0)
        })
    }

    address = AutoCompleteTextView(this).apply {
        hint = "Search or enter address"
        isSingleLine = true
        threshold = 2
        suggestionsAdapter = object : ArrayAdapter<String>(this@buildBrowserUi, android.R.layout.simple_dropdown_item_1line, mutableListOf()) {
            private val localFilter = object : android.widget.Filter() {
                override fun performFiltering(constraint: CharSequence?) = FilterResults().apply { values = emptyList<String>(); count = 0 }
                override fun publishResults(constraint: CharSequence?, results: FilterResults?) {
                    clear(); addAll(currentAddressSuggestions); notifyDataSetChanged()
                }
            }
            override fun getFilter(): android.widget.Filter = localFilter
        }
        setAdapter(suggestionsAdapter)
        setOnItemClickListener { parent, _, position, _ -> navigateInput(parent.getItemAtPosition(position).toString()) }
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) { updateAddressSuggestions(s?.toString().orEmpty()) }
        })
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        setTextColor(foreground)
        setHintTextColor(muted)
        setPadding(dp(13), 0, dp(9), 0)
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(15).toFloat()
            setColor(surface)
        }
        setOnEditorActionListener { _, actionId, event ->
            val hardwareEnter = actionId == EditorInfo.IME_NULL && event?.let { it.keyCode == android.view.KeyEvent.KEYCODE_ENTER && !it.isShiftPressed } == true
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_GO || hardwareEnter) { navigateInput(text.toString()); true } else false
        }
    }
    addressBar.addView(address, LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(2), 0, dp(3), 0) })
    providerButton = action(addressBar, settings.read().searchProvider.label.take(3).uppercase(), 0.72f) { chooseSearchProvider() }
    // Enter/Search submits the address; no separate Go button is shown.

    action(toolbar, "‹", click = { if (isBrowserReady) browser.goBack() })
    action(toolbar, "›", click = { if (isBrowserReady) browser.goForward() })
    action(toolbar, "⌂", accent = true, click = { navigate(settings.read().homePage) })
    tabButton = action(toolbar, "0 tabs", 1.25f, click = { showTabs() })
    action(toolbar, "⋮", click = { showMenu(toolbar.getChildAt(toolbar.childCount - 1)) })

    status = TextView(this).apply {
        text = "Nova · Ready"
        setTextColor(muted)
        textSize = 11f
        setPadding(dp(15), dp(2), dp(12), dp(5))
    }
    browserContainer = FrameLayout(this).apply { setBackgroundColor(pageBackground) }
    compactTabStripContent = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    compactTabStrip = android.widget.HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        setPadding(dp(8), dp(2), dp(8), dp(2))
        addView(compactTabStripContent, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        visibility = View.GONE
    }
    browserChrome = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(compactTabStrip, LinearLayout.LayoutParams(-1, dp(38)))
        addView(addressBar)
        addView(status)
    }
    root.addView(browserChrome)
    root.addView(browserContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    root.addView(toolbar)
    setContentView(root)
}

internal fun MainActivity.updateAddressBarVisibility(isHome: Boolean) {
    if (::addressBar.isInitialized) addressBar.visibility = if (isHome) View.GONE else View.VISIBLE
}

internal fun MainActivity.updateAddressSuggestions(query: String) {
    if (!::history.isInitialized || !::bookmarks.isInitialized) return
    currentAddressSuggestions = com.nova.browser.NavigationSuggestions.suggest(
        query, history.recent(80).map { it.url } + bookmarks.all().map { it.url }, 8)
    suggestionsAdapter.clear(); suggestionsAdapter.addAll(currentAddressSuggestions); suggestionsAdapter.notifyDataSetChanged()
    if (currentAddressSuggestions.isNotEmpty() && address.hasFocus()) address.showDropDown() else address.dismissDropDown()
}
