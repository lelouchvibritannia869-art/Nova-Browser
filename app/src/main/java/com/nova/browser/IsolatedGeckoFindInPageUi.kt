package com.nova.browser

import android.app.AlertDialog
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import org.mozilla.geckoview.GeckoSession

/**
 * Owns the isolated Gecko Find in Page dialog and its debounced search lifecycle.
 * The Activity remains the source of truth for session identity and page generation.
 */
internal class IsolatedGeckoFindInPageUi(
    private val activity: ComponentActivity,
    private val activeSession: GeckoSession,
    private val currentPageGeneration: () -> Long,
    private val isSessionCurrent: () -> Boolean,
    private val getPageInvalidation: () -> (() -> Unit)?,
    private val setPageInvalidation: ((() -> Unit)?) -> Unit
) {
    fun show() {val query = EditText(activity).apply {
            hint = "Find on this page"
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        val count = TextView(activity).apply {
            text = "Enter text to search"
            contentDescription = text
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(query)
            addView(count)
        }
        var generation = 0
        var pendingSearch: Runnable? = null
        var lastSubmittedQuery = ""
        var searchNeedsRestart = false
        var dialog: AlertDialog? = null
        fun updateCount(value: String) {
            count.text = value
            count.contentDescription = value
        }
        fun search(forward: Boolean, isNewSearch: Boolean) {
            val text = query.text.toString().trim()
            if (text.isEmpty()) {
                generation++
                lastSubmittedQuery = ""
                updateCount("Enter text to search")
                activeSession.finder.clear()
                return
            }
            val beginNewSearch = FindInPageQueryPolicy.shouldStartNewSearch(
                query = text,
                lastSubmittedQuery = lastSubmittedQuery,
                isNewSearch = isNewSearch,
                needsRestart = searchNeedsRestart
            )
            lastSubmittedQuery = text
            val request = ++generation
            val pageGeneration = currentPageGeneration()
            searchNeedsRestart = false
            val flags = if (forward) GeckoSession.FINDER_FIND_FORWARD else GeckoSession.FINDER_FIND_BACKWARDS
            activeSession.finder.displayFlags = GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL
            runCatching {
                activeSession.finder.find(if (beginNewSearch) text else null, flags).accept(
                    { result ->
                        activity.runOnUiThread {
                            if (request != generation || pageGeneration != currentPageGeneration() || dialog?.isShowing != true ||
                                !isSessionCurrent() || query.text.toString().trim() != text) return@runOnUiThread
                            updateCount(when {
                                result == null -> "Search unavailable"
                                result.total < 0 -> if (result.current == 0) "No matches" else "Match ${result.current} · total unavailable"
                                result.total == 0 -> "No matches"
                                else -> "${result.current.coerceAtLeast(1)} of ${result.total}"
                            })
                        }
                    },
                    {
                        activity.runOnUiThread {
                            if (request == generation && pageGeneration == currentPageGeneration() && dialog?.isShowing == true) updateCount("Search unavailable")
                        }
                    }
                )
            }.onFailure { updateCount("Search unavailable") }
        }
        val pageInvalidation: () -> Unit = {
            generation++
            pendingSearch?.let(query::removeCallbacks)
            lastSubmittedQuery = ""
            searchNeedsRestart = query.text.isNotBlank()
            activeSession.finder.clear()
            updateCount("Page changed · search again")
        }
        setPageInvalidation(pageInvalidation)
        val created = AlertDialog.Builder(activity)
            .setTitle("Find in page")
            .setView(content)
            .setNegativeButton("Previous", null)
            .setNeutralButton("Next", null)
            .setPositiveButton("Done", null)
            .create()
        dialog = created
        val watcher = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                pendingSearch?.let(query::removeCallbacks)
                val text = s?.toString().orEmpty()
                searchNeedsRestart = text.trim() != lastSubmittedQuery
                if (text.isBlank()) {
                    search(true, true)
                    return
                }
                val task = Runnable { search(true, true) }
                pendingSearch = task
                query.postDelayed(task, 220)
            }
        }
        created.setOnShowListener {
            created.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                pendingSearch?.let(query::removeCallbacks)
                search(false, query.text.toString().trim() != lastSubmittedQuery)
            }
            created.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                pendingSearch?.let(query::removeCallbacks)
                search(true, query.text.toString().trim() != lastSubmittedQuery)
            }
            query.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_GO) {
                    pendingSearch?.let(query::removeCallbacks)
                    search(true, true)
                    true
                } else false
            }
            query.addTextChangedListener(watcher)
            query.requestFocus()
        }
        created.setOnDismissListener {
            generation++
            pendingSearch?.let(query::removeCallbacks)
            query.removeTextChangedListener(watcher)
            activeSession.finder.clear()
            if (getPageInvalidation() === pageInvalidation) setPageInvalidation(null)
        }
        created.show()
    
    }
}
