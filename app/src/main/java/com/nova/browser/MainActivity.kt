package com.nova.browser

import android.app.Activity
import android.content.Intent
import android.app.AlertDialog
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.PopupMenu
import com.nova.browser.data.BookmarkRepository
import com.nova.browser.data.DownloadRepository
import com.nova.browser.data.BrowserSettingsRepository
import com.nova.browser.data.NavigationHistoryRepository
import com.nova.browser.data.SearchProvider
import com.nova.browser.engine.EngineType
import com.nova.browser.engine.GeckoBrowserEngine
import java.net.URLEncoder

class MainActivity : Activity() {
    private lateinit var browser: GeckoBrowserEngine
    private lateinit var history: NavigationHistoryRepository
    private lateinit var bookmarks: BookmarkRepository
    private lateinit var settings: BrowserSettingsRepository
    private lateinit var downloads: DownloadRepository
    private lateinit var address: AutoCompleteTextView
    private lateinit var status: TextView
    private var currentUrl = "https://www.google.com"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        history = NavigationHistoryRepository(this)
        bookmarks = BookmarkRepository(this)
        settings = BrowserSettingsRepository(this)
        downloads = DownloadRepository(this)
        window.statusBarColor = Color.rgb(16, 16, 16)
        window.navigationBarColor = Color.BLACK
        buildBrowserUi()
        browser = GeckoBrowserEngine(this)
        val root = findViewById<LinearLayout>(android.R.id.content).getChildAt(0) as LinearLayout
        root.addView(browser.view, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        navigate(settings.read().homePage)
    }

    private fun buildBrowserUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(16, 16, 16))
        }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(8), dp(6), dp(6))
        }
        fun action(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(43, 43, 43))
            setOnClickListener { onClick() }
            toolbar.addView(this, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                setMargins(dp(2), 0, dp(2), 0)
            })
        }
        action("‹") { if (::browser.isInitialized) browser.goBack() }
        action("›") { if (::browser.isInitialized) browser.goForward() }
        action("⌂") { navigate(settings.read().homePage) }

        address = AutoCompleteTextView(this).apply {
            hint = "Search or enter address"
            isSingleLine = true
            threshold = 2
            setAdapter(ArrayAdapter(this@MainActivity, android.R.layout.simple_dropdown_item_1line, mutableListOf<String>()))
            setOnItemClickListener { parent, _, position, _ ->
                navigateInput(parent.getItemAtPosition(position).toString())
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) { updateAddressSuggestions(s?.toString().orEmpty()) }
            })
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            setPadding(dp(10), 0, dp(10), 0)
            setBackgroundColor(Color.rgb(42, 42, 42))
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) {
                    navigateInput(text.toString())
                    true
                } else false
            }
        }
        toolbar.addView(address, LinearLayout.LayoutParams(0, dp(44), 4f).apply {
            setMargins(dp(3), 0, dp(3), 0)
        })
        action("Go") { navigateInput(address.text.toString()) }
        action("☆") { addCurrentBookmark() }
        action("⋮") { showMenu(toolbar.getChildAt(toolbar.childCount - 1)) }

        status = TextView(this).apply {
            text = "Nova · Gecko engine"
            setTextColor(Color.LTGRAY)
            textSize = 11f
            setPadding(dp(12), dp(3), dp(12), dp(6))
        }
        root.addView(toolbar)
        root.addView(status)
        setContentView(root)
    }

    private fun showMenu(anchor: android.view.View) {
        PopupMenu(this, anchor).apply {
            menu.add("Bookmarks").setOnMenuItemClickListener { showBookmarks(); true }
            menu.add("History").setOnMenuItemClickListener { showHistory(); true }
            menu.add("Search engine").setOnMenuItemClickListener { chooseSearchProvider(); true }
            menu.add("Share page").setOnMenuItemClickListener { shareCurrentPage(); true }
            menu.add("Download page").setOnMenuItemClickListener { downloadCurrentPage(); true }
            menu.add("Downloads").setOnMenuItemClickListener { showDownloads(); true }
            menu.add("Settings info").setOnMenuItemClickListener {
                val value = settings.read()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Nova settings")
                    .setMessage(
                        "Home page: ${value.homePage}\nSearch: ${value.searchProvider.label}\n" +
                        "Dark theme preference: ${value.darkMode}\nData Saver preference: ${value.dataSaver}\n" +
                        "Tracking protection preference: ${value.trackingProtection}\n\n" +
                        "Some preferences are stored locally; engine-level enforcement is not yet implemented."
                    )
                    .setPositiveButton("OK", null).show()
                true
            }
            menu.add("Reload").setOnMenuItemClickListener {
                if (::browser.isInitialized) browser.reload()
                true
            }
            show()
        }
    }

    private fun navigateInput(input: String) {
        val raw = input.trim()
        if (raw.isEmpty()) return
        val resolved = runCatching { com.nova.browser.engine.NovaCore.resolveNavigation(raw) }.getOrNull()
        if (resolved == null) {
            Toast.makeText(this, "This address is not supported", Toast.LENGTH_SHORT).show()
            return
        }
        val target = if (resolved.startsWith("SEARCH:")) {
            val provider = settings.read().searchProvider
            provider.template + URLEncoder.encode(resolved.removePrefix("SEARCH:"), "UTF-8")
        } else resolved
        navigate(target)
    }

    private fun navigate(url: String) {
        if (!::browser.isInitialized) return
        currentUrl = url
        address.setText(url)
        val load = runCatching { browser.loadUrl(url) }
        if (load.isFailure) {
            status.text = "Page could not be opened"
            Toast.makeText(this, "Could not open this page", Toast.LENGTH_SHORT).show()
            return
        }
        history.record(url, url, EngineType.GECKO)
        status.text = "Nova · Gecko engine"
    }

    private fun updateAddressSuggestions(query: String) {
        if (!::history.isInitialized || !::bookmarks.isInitialized || !::address.isInitialized) return
        val adapter = address.adapter as? ArrayAdapter<String> ?: return
        val matches = NavigationSuggestions.suggest(
            query,
            history.recent(80).map { it.url } + bookmarks.all().map { it.url },
            8
        )
        adapter.clear()
        adapter.addAll(matches)
        adapter.notifyDataSetChanged()
        if (matches.isNotEmpty() && address.hasFocus()) address.showDropDown() else address.dismissDropDown()
    }

    private fun chooseSearchProvider() {
        val providers = SearchProvider.values()
        AlertDialog.Builder(this)
            .setTitle("Search engine")
            .setItems(providers.map { it.label }.toTypedArray()) { _, which ->
                settings.update { it.copy(searchProvider = providers[which]) }
                Toast.makeText(this, "Search engine: ${providers[which].label}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun shareCurrentPage() {
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, currentUrl)
        }
        runCatching { startActivity(Intent.createChooser(share, "Share page")) }
            .onFailure { Toast.makeText(this, "No app is available to share this page", Toast.LENGTH_SHORT).show() }
    }

    private fun downloadCurrentPage() {
        val id = downloads.enqueue(currentUrl, currentUrl)
        Toast.makeText(
            this,
            if (id == null) "This page cannot be downloaded" else "Download started",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun showDownloads() {
        val items = downloads.all()
        if (items.isEmpty()) {
            AlertDialog.Builder(this).setTitle("Downloads").setMessage("No downloads yet.")
                .setPositiveButton("OK", null).show()
            return
        }
        AlertDialog.Builder(this).setTitle("Downloads")
            .setItems(items.map { "${it.title}\n${it.url}" }.toTypedArray(), null)
            .setPositiveButton("Close", null).show()
    }

    private fun addCurrentBookmark() {
        val saved = bookmarks.add(currentUrl, currentUrl)
        Toast.makeText(this, if (saved == null) "Only HTTP(S) pages can be bookmarked"
            else "Bookmark saved", Toast.LENGTH_SHORT).show()
    }

    private fun showBookmarks() {
        val items = bookmarks.all()
        if (items.isEmpty()) {
            AlertDialog.Builder(this).setTitle("Bookmarks").setMessage("No bookmarks yet.")
                .setPositiveButton("OK", null).show()
            return
        }
        AlertDialog.Builder(this).setTitle("Bookmarks")
            .setItems(items.map { it.title }.toTypedArray()) { _, which -> navigate(items[which].url) }
            .setNegativeButton("Close", null).show()
    }

    private fun showHistory() {
        val items = history.recent(100)
        if (items.isEmpty()) {
            AlertDialog.Builder(this).setTitle("History").setMessage("No browsing history yet.")
                .setPositiveButton("OK", null).show()
            return
        }
        AlertDialog.Builder(this).setTitle("History")
            .setItems(items.map { it.title }.toTypedArray()) { _, which -> navigate(items[which].url) }
            .setNegativeButton("Close", null).show()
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
