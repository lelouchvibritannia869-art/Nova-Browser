package com.nova.browser.ui.navigation

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.nova.browser.engine.BrowserEngine

/** Owns the find-in-page dialog and cancels stale searches when the page changes. */
internal class BrowserFindInPageUi(
    private val context: Activity,
    private val engine: BrowserEngine,
    private val tabId: String,
    private val currentPageGeneration: () -> Long,
    private val isCurrentEngine: () -> Boolean,
    private val isActiveTab: () -> Boolean,
    private val onPageInvalidationChanged: ((() -> Unit)?) -> Unit,
    private val clearPageInvalidation: (() -> Unit) -> Unit,
    private val dp: (Int) -> Int
) {
    fun show() {
        val sessionGuard = FindInPageSessionGuard(currentPageGeneration, isCurrentEngine, isActiveTab)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(4))
        }
        val queryInput = EditText(context).apply {
            hint = "Find on this page"
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            setSelectAllOnFocus(false)
            minHeight = dp(48)
        }
        val matchCount = TextView(context).apply {
            text = "Enter text to find"
            textSize = 12f
            setPadding(dp(6), 0, dp(6), 0)
            contentDescription = text
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        fun findButton(label: String, description: String, click: () -> Unit) = Button(context).apply {
            text = label
            contentDescription = description
            isAllCaps = false
            minWidth = dp(48)
            minimumWidth = dp(48)
            minHeight = dp(48)
            minimumHeight = dp(48)
            setPadding(dp(4), 0, dp(4), 0)
            setOnClickListener { click() }
        }
        val previousButton = findButton("↑", "Previous match") {}
        val nextButton = findButton("↓", "Next match") {}
        row.addView(queryInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(matchCount)
        row.addView(previousButton)
        row.addView(nextButton)

        val dialog = AlertDialog.Builder(context)
            .setTitle("Find in page")
            .setView(row)
            .setNegativeButton("Done", null)
            .create()
        var requestVersion = 0
        var pendingSearch: Runnable? = null
        var lastSubmittedQuery = ""
        fun updateMatchCount(value: String) {
            matchCount.text = value
            matchCount.contentDescription = value
        }
        fun issueFind(query: String, forward: Boolean, newSearch: Boolean) {
            val normalized = query.trim()
            if (normalized.isEmpty()) {
                requestVersion++
                lastSubmittedQuery = ""
                updateMatchCount("Enter text to find")
                engine.clearFindInPage()
                return
            }
            lastSubmittedQuery = normalized
            val thisRequest = ++requestVersion
            val thisPageGeneration = currentPageGeneration()
            updateMatchCount("Searching…")
            engine.findInPage(normalized, forward, newSearch) { result ->
                context.runOnUiThread {
                    if (thisRequest != requestVersion || !sessionGuard.isCurrent(thisPageGeneration) ||
                        !dialog.isShowing) return@runOnUiThread
                    updateMatchCount(when {
                        result == null -> "Search unavailable"
                        result.totalMatches == 0 || result.activeMatch == 0 -> "No matches"
                        result.totalMatches < 0 -> "Match ${result.activeMatch} · total unavailable"
                        else -> "${result.activeMatch}/${result.totalMatches}"
                    })
                }
            }
        }
        val pageInvalidation: () -> Unit = {
            requestVersion++
            pendingSearch?.let(queryInput::removeCallbacks)
            lastSubmittedQuery = ""
            engine.clearFindInPage()
            updateMatchCount("Page changed · search again")
        }
        onPageInvalidationChanged(pageInvalidation)
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                pendingSearch?.let(queryInput::removeCallbacks)
                val query = s?.toString().orEmpty()
                requestVersion++
                if (query.isBlank()) {
                    lastSubmittedQuery = ""
                    updateMatchCount("Enter text to find")
                    engine.clearFindInPage()
                    return
                }
                val search = Runnable { issueFind(query, true, true) }
                pendingSearch = search
                queryInput.postDelayed(search, 220)
            }
        }
        queryInput.addTextChangedListener(watcher)
        queryInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_GO) {
                pendingSearch?.let(queryInput::removeCallbacks)
                issueFind(queryInput.text.toString(), true, true)
                true
            } else false
        }
        previousButton.setOnClickListener {
            pendingSearch?.let(queryInput::removeCallbacks)
            val query = queryInput.text.toString()
            issueFind(query, false, query.trim() != lastSubmittedQuery)
        }
        nextButton.setOnClickListener {
            pendingSearch?.let(queryInput::removeCallbacks)
            val query = queryInput.text.toString()
            issueFind(query, true, query.trim() != lastSubmittedQuery)
        }
        dialog.setOnDismissListener {
            pendingSearch?.let(queryInput::removeCallbacks)
            queryInput.removeTextChangedListener(watcher)
            engine.clearFindInPage()
            clearPageInvalidation(pageInvalidation)
        }
        dialog.setOnShowListener {
            queryInput.requestFocus()
            (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
                ?.showSoftInput(queryInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
        dialog.show()
    }
}
