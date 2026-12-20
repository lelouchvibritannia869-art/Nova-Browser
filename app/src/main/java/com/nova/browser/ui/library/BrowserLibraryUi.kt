package com.nova.browser.ui.library

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Intent
import android.graphics.Color
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import android.widget.AdapterView
import com.nova.browser.data.Bookmark
import com.nova.browser.data.BookmarkRepository
import com.nova.browser.data.BrowserSettingsRepository
import com.nova.browser.data.DownloadCancelResult
import com.nova.browser.data.DownloadProgress
import com.nova.browser.data.DownloadRecord
import com.nova.browser.data.DownloadRepository
import com.nova.browser.data.NavigationHistoryRepository
import com.nova.browser.data.ReadingListEntry
import com.nova.browser.data.ReadingListRepository
import com.nova.browser.engine.BrowserTabManager
import com.nova.browser.ui.CurrentValueProvider
import com.nova.browser.ui.CurrentLibraryPageProvider
import com.nova.browser.engine.TabMode

/** Owns bookmarks, Reading List, history, and downloads presentation. */
internal class BrowserLibraryUi(
    private val context: Activity,
    private val bookmarks: BookmarkRepository,
    private val readingList: ReadingListRepository,
    private val history: NavigationHistoryRepository,
    private val downloads: DownloadRepository,
    private val settings: BrowserSettingsRepository,
    private val tabManagerProvider: CurrentValueProvider<BrowserTabManager>,
    private val currentUrl: () -> String,
    private val dp: (Int) -> Int,
    private val simpleWatcher: (() -> Unit) -> TextWatcher,
    private val navigate: (String) -> Unit,
    private val promptText: (String, String, (String) -> Unit) -> Unit
) {
    private val currentPageProvider = CurrentLibraryPageProvider(
        managerProvider = tabManagerProvider,
        activeTab = { it.active() },
        isNormalTab = { it.mode == TabMode.NORMAL },
        url = { it.url },
        title = { it.title },
        fallbackUrl = currentUrl
    )

    fun addCurrentBookmark() {
        val pageUrl = currentUrl()
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val title = EditText(context).apply { hint = "Bookmark title"; setText(pageUrl) }
        val folder = EditText(context).apply { hint = "Folder"; setText("Bookmarks") }
        box.addView(title); box.addView(folder)
        AlertDialog.Builder(context).setTitle("Save bookmark").setView(box).setPositiveButton("Save") { _, _ ->
            val result = runCatching { bookmarks.add(pageUrl, title.text.toString(), folder.text.toString()) }
            val message = result.fold(
                onSuccess = { saved -> if (saved == null) "Only HTTP(S) pages can be bookmarked" else "Bookmark saved" },
                onFailure = { "Bookmark couldn't be saved. Please try again." }
            )
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }.setNegativeButton("Cancel", null).show()
    }

    fun showBookmarks() {
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(4)) }
        val search = EditText(context).apply { hint = "Search bookmarks" }
        val folder = Spinner(context)
        val list = ListView(context)
        val folders = bookmarks.folders()
        folder.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, folders)
        box.addView(search); box.addView(folder); box.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(360)))
        var rows = emptyList<Bookmark>()
        fun refresh() {
            rows = bookmarks.search(search.text.toString(), folder.selectedItem?.toString())
            list.adapter = ArrayAdapter(context, android.R.layout.simple_list_item_2, android.R.id.text1,
                rows.map { "${it.title}\n${it.folder} · ${it.url}" })
        }
        search.addTextChangedListener(simpleWatcher { refresh() }); folder.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = refresh()
        }
        list.setOnItemClickListener { _, _, position, _ -> navigate(rows[position].url) }
        list.setOnItemLongClickListener { _, _, position, _ -> showBookmarkActions(rows[position]); true }
        AlertDialog.Builder(context).setTitle("Bookmarks").setView(box).setPositiveButton("Done", null)
            .setNeutralButton("Add current") { _, _ -> addCurrentBookmark() }.show()
        refresh()
    }

    private fun showBookmarkActions(bookmark: Bookmark) {
        val actions = arrayOf("Open", "Rename", "Move to folder", "Delete")
        AlertDialog.Builder(context).setTitle(bookmark.title).setItems(actions) { _, which -> when (which) {
            0 -> navigate(bookmark.url)
            1 -> promptText("Bookmark title", bookmark.title) { title -> performBookmarkEdit { bookmarks.updateTitle(bookmark.id, title) } }
            2 -> promptText("Folder name", bookmark.folder) { folder -> performBookmarkEdit { bookmarks.moveToFolder(bookmark.id, folder) } }
            3 -> AlertDialog.Builder(context).setMessage("Delete this bookmark?").setPositiveButton("Delete") { _, _ ->
                performBookmarkEdit { bookmarks.remove(bookmark.id) }
            }
                .setNegativeButton("Cancel", null).show()
        } }.show()
    }

    private fun performBookmarkEdit(action: () -> Unit) {
        runCatching(action).onFailure {
            Toast.makeText(context, "Bookmark edit wasn't saved. Please try again.", Toast.LENGTH_LONG).show()
        }
    }

    fun addCurrentToReadingList() {
        val currentPage = currentPageProvider.currentPage()
        if (currentPage == null) {
            Toast.makeText(context, "Reading List saves pages only from Normal tabs", Toast.LENGTH_LONG).show()
            return
        }
        val message = runCatching { readingList.add(currentPage.url, currentPage.title) }.fold(
            onSuccess = { entry -> if (entry == null) "Only HTTP(S) pages can be saved" else "Saved to Reading List" },
            onFailure = { "Reading List couldn't be saved. Please try again." }
        )
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    fun showReadingList() {
        if (tabManagerProvider.current().active()?.mode != TabMode.NORMAL) {
            Toast.makeText(context, "Reading List is unavailable in Private and Guest tabs", Toast.LENGTH_LONG).show()
            return
        }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(4))
        }
        val search = EditText(context).apply { hint = "Search Reading List" }
        val unread = CheckBox(context).apply { text = "Unread only" }
        val list = ListView(context)
        val empty = TextView(context).apply {
            text = "No saved pages. Use the menu to save an HTTP(S) page for later."
            setPadding(dp(16), dp(20), dp(16), dp(20))
            gravity = Gravity.CENTER
        }
        box.addView(search)
        box.addView(unread)
        box.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(360)))
        box.addView(empty)
        list.emptyView = empty
        var rows = emptyList<ReadingListEntry>()
        fun refresh() {
            rows = readingList.search(search.text.toString(), unread.isChecked)
            list.adapter = ArrayAdapter(context, android.R.layout.simple_list_item_2, android.R.id.text1,
                rows.map { entry -> "${if (entry.isRead) "Read" else "Unread"} · ${entry.title}\n${entry.url}" })
        }
        search.addTextChangedListener(simpleWatcher { refresh() })
        unread.setOnCheckedChangeListener { _, _ -> refresh() }
        list.setOnItemClickListener { _, _, position, _ -> navigate(rows[position].url) }
        list.setOnItemLongClickListener { _, _, position, _ ->
            showReadingListActions(rows[position]) { refresh() }
            true
        }
        AlertDialog.Builder(context).setTitle("Reading List").setView(box)
            .setPositiveButton("Done", null)
            .setNeutralButton("Save current") { _, _ -> addCurrentToReadingList() }
            .show()
        refresh()
    }

    private fun showReadingListActions(entry: ReadingListEntry, onChanged: () -> Unit) {
        val toggleAction = if (entry.isRead) "Mark unread" else "Mark read"
        AlertDialog.Builder(context).setTitle(entry.title)
            .setItems(arrayOf("Open", toggleAction, "Remove from Reading List")) { _, which ->
                when (which) {
                    0 -> navigate(entry.url)
                    1 -> runCatching { readingList.setRead(entry.id, !entry.isRead) }
                        .onSuccess { onChanged() }
                        .onFailure { Toast.makeText(context, "Reading List couldn't be updated.", Toast.LENGTH_LONG).show() }
                    2 -> AlertDialog.Builder(context).setMessage("Remove this saved page?")
                        .setPositiveButton("Remove") { _, _ ->
                            runCatching { readingList.remove(entry.id) }
                                .onSuccess { onChanged() }
                                .onFailure { Toast.makeText(context, "Reading List couldn't be updated.", Toast.LENGTH_LONG).show() }
                        }.setNegativeButton("Cancel", null).show()
                }
            }.show()
    }

    fun showHistory() {
        val dark = settings.read().darkMode
        val background = Color.parseColor(if (dark) "#17151D" else "#F5F4F8")
        val surface = Color.parseColor(if (dark) "#24212C" else "#FFFFFF")
        val foreground = Color.parseColor(if (dark) "#E7E1EF" else "#40384A")
        val muted = Color.parseColor(if (dark) "#B8B1C2" else "#827B89")
        val divider = Color.parseColor(if (dark) "#393442" else "#E9E5EE")
        val accent = Color.parseColor("#9B86C8")
        val selectedBackground = Color.parseColor(if (dark) "#342D40" else "#F0EBF8")
        val dialog = android.app.Dialog(context)
        val page = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(background)
            setPadding(dp(15), dp(8), dp(15), dp(8))
        }
        fun label(textValue: String, size: Float, color: Int, bold: Boolean = false) =
            TextView(context).apply {
                text = textValue
                textSize = size
                setTextColor(color)
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER_VERTICAL
            }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, 0, dp(5))
        }
        val title = label("History", 21f, foreground, true)
        header.addView(title, LinearLayout.LayoutParams(0, dp(48), 1f))
        val trashButton = Button(context).apply {
            text = "🗑"
            textSize = 18f
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            setPadding(0, 0, 0, 0)
            this.background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            setTextColor(foreground)
        }
        val closeButton = Button(context).apply {
            text = "×"
            textSize = 26f
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            setPadding(0, 0, 0, 0)
            this.background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            setTextColor(foreground)
        }
        header.addView(trashButton, LinearLayout.LayoutParams(dp(42), dp(44)))
        header.addView(closeButton, LinearLayout.LayoutParams(dp(42), dp(44)))
        page.addView(header)

        val searchBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(10), 0)
            this.background = android.graphics.drawable.GradientDrawable().apply {
                setColor(surface)
                cornerRadius = dp(13).toFloat()
                setStroke(dp(1), divider)
            }
        }
        searchBox.addView(label("⌕", 21f, muted), LinearLayout.LayoutParams(dp(25), dp(42)))
        val search = EditText(context).apply {
            hint = "Search history"
            textSize = 14f
            setTextColor(foreground)
            setHintTextColor(muted)
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            this.background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            setPadding(dp(3), 0, 0, 0)
        }
        searchBox.addView(search, LinearLayout.LayoutParams(0, dp(42), 1f))
        page.addView(searchBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply {
            bottomMargin = dp(5)
        })

        val scroll = ScrollView(context).apply { isFillViewport = true; clipToPadding = false }
        val rowsColumn = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(rowsColumn, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        page.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val selectedUrls = linkedSetOf<String>()
        var visibleRows = emptyList<com.nova.browser.engine.NavigationRecord>()
        val dateKey = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.getDefault())
        val timeFormat = java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault())
        val todayKey = dateKey.format(java.util.Date())
        val yesterdayKey = dateKey.format(java.util.Date(System.currentTimeMillis() - 24L * 60L * 60L * 1000L))

        fun refresh() {
            rowsColumn.removeAllViews()
            val query = search.text?.toString()?.trim().orEmpty()
            visibleRows = history.search(query, 500)
            title.text = if (selectedUrls.isEmpty()) "History" else "${selectedUrls.size} selected"
            if (visibleRows.isEmpty()) {
                rowsColumn.addView(label(if (query.isEmpty()) "No browsing history yet" else "No matching history", 13f, muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(42), 0, dp(42))
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(100)))
                return
            }
            var previousGroup = ""
            visibleRows.forEach { entry ->
                val visited = java.util.Date(entry.visitedAt)
                val key = if (entry.visitedAt > 0L) dateKey.format(visited) else "older"
                val group = when (key) {
                    todayKey -> "TODAY"
                    yesterdayKey -> "YESTERDAY"
                    "older" -> "OLDER"
                    else -> java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(visited).uppercase()
                }
                if (group != previousGroup) {
                    rowsColumn.addView(label(group, 10f, muted, true).apply {
                        letterSpacing = 0.09f
                        setPadding(dp(2), dp(11), 0, dp(5))
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(27)))
                    previousGroup = group
                }
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(5), 0, dp(3), 0)
                    if (entry.url in selectedUrls) setBackgroundColor(selectedBackground)
                }
                val host = runCatching { java.net.URI(entry.url).host.orEmpty() }.getOrDefault("")
                val favicon = label(host.firstOrNull()?.uppercaseChar()?.toString() ?: "•", 11f, accent, true).apply {
                    gravity = Gravity.CENTER
                    this.background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(selectedBackground)
                        cornerRadius = dp(7).toFloat()
                    }
                }
                row.addView(favicon, LinearLayout.LayoutParams(dp(25), dp(25)).apply { rightMargin = dp(9) })
                row.addView(label(entry.url, 12f, foreground), LinearLayout.LayoutParams(0, dp(42), 1f))
                row.addView(label(if (entry.visitedAt > 0L) timeFormat.format(visited) else "", 10f, muted).apply {
                    gravity = Gravity.CENTER_VERTICAL or Gravity.RIGHT
                })
                row.setOnClickListener {
                    if (selectedUrls.isNotEmpty()) {
                        if (!selectedUrls.add(entry.url)) selectedUrls.remove(entry.url)
                        refresh()
                    } else navigate(entry.url)
                }
                row.setOnLongClickListener {
                    if (!selectedUrls.add(entry.url)) selectedUrls.remove(entry.url)
                    refresh()
                    true
                }
                rowsColumn.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(43)))
                rowsColumn.addView(View(context).apply { setBackgroundColor(divider) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
            }
        }

        fun confirmDelete(message: String, action: () -> Boolean) {
            AlertDialog.Builder(context)
                .setTitle("Delete browsing history?")
                .setMessage(message)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete") { _, _ ->
                    runCatching(action).onSuccess { saved ->
                        if (saved) {
                            selectedUrls.clear()
                            refresh()
                            Toast.makeText(context, "Browsing history deleted", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, "History couldn't be deleted. Please try again.", Toast.LENGTH_LONG).show()
                        }
                    }.onFailure {
                        Toast.makeText(context, "History couldn't be deleted. Please try again.", Toast.LENGTH_LONG).show()
                    }
                }.show()
        }

        val rangePopupContent = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(9))
            setBackground(android.graphics.drawable.GradientDrawable().apply {
                setColor(surface)
                cornerRadius = dp(15).toFloat()
                setStroke(dp(1), divider)
            })
            elevation = dp(14).toFloat()
        }
        rangePopupContent.addView(label("Clear browsing history", 12f, foreground, true).apply {
            setPadding(dp(3), dp(2), 0, dp(8))
        })
        val rangeOptions = listOf(
            "Last 15 minutes" to 15L * 60_000L,
            "Last hour" to 60L * 60_000L,
            "Last 6 hours" to 6L * 60L * 60_000L,
            "Last 12 hours" to 12L * 60L * 60_000L,
            "Last 24 hours" to 24L * 60L * 60_000L,
            "Last 1 week" to 7L * 24L * 60L * 60_000L,
            "All time" to Long.MAX_VALUE
        )
        val radioGroup = android.widget.RadioGroup(context).apply { orientation = android.widget.RadioGroup.VERTICAL }
        var selectedRange = rangeOptions[4]
        rangeOptions.forEachIndexed { index, option ->
            val radio = android.widget.RadioButton(context).apply {
                text = option.first
                textSize = 12f
                setTextColor(foreground)
                buttonTintList = android.content.res.ColorStateList.valueOf(accent)
                id = View.generateViewId()
                setPadding(dp(2), 0, 0, 0)
            }
            radioGroup.addView(radio, android.widget.RadioGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(34)))
            if (index == 4) radio.isChecked = true
            radio.setOnClickListener { selectedRange = option }
        }
        rangePopupContent.addView(radioGroup)
        val popupButtons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        val popupCancel = Button(context).apply { text = "Cancel"; isAllCaps = false; textSize = 11f; setTextColor(foreground) }
        val popupDelete = Button(context).apply { text = "Delete"; isAllCaps = false; textSize = 11f; setTextColor(Color.WHITE); backgroundTintList = android.content.res.ColorStateList.valueOf(accent) }
        popupButtons.addView(popupCancel)
        popupButtons.addView(popupDelete)
        rangePopupContent.addView(popupButtons)
        val rangePopup = android.widget.PopupWindow(rangePopupContent, dp(220), ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = true
            elevation = dp(14).toFloat()
        }
        trashButton.setOnClickListener {
            if (selectedUrls.isNotEmpty()) {
                confirmDelete("Delete ${selectedUrls.size} selected history item(s)? Bookmarks and downloads will not be affected.") {
                    history.removeAll(selectedUrls.toList())
                }
            } else if (!rangePopup.isShowing) {
                rangePopup.showAsDropDown(trashButton, -dp(220) + trashButton.width, dp(2))
            }
        }
        popupCancel.setOnClickListener { rangePopup.dismiss() }
        popupDelete.setOnClickListener {
            rangePopup.dismiss()
            val cutoff = selectedRange.second
            val description = selectedRange.first.lowercase()
            confirmDelete("Delete history from $description? This cannot be undone.") {
                if (cutoff == Long.MAX_VALUE) history.clear()
                else {
                    val threshold = System.currentTimeMillis() - cutoff
                    history.removeVisitedSince(threshold)
                }
            }
        }

        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(7), dp(2), dp(2))
        }
        val count = label("Normal browsing history", 10f, muted)
        footer.addView(count, LinearLayout.LayoutParams(0, dp(30), 1f))
        val done = Button(context).apply {
            text = "Done"
            isAllCaps = false
            textSize = 12f
            setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(accent)
            setOnClickListener { rangePopup.dismiss(); dialog.dismiss() }
        }
        footer.addView(done)
        page.addView(footer)
        search.addTextChangedListener(simpleWatcher { refresh() })
        closeButton.setOnClickListener { rangePopup.dismiss(); dialog.dismiss() }
        dialog.setContentView(page)
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(background))
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dialog.setOnDismissListener { rangePopup.dismiss() }
        refresh()
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    fun showDownloads() {
        val scroll = ScrollView(context)
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)) }
        scroll.addView(column)
        fun refresh() {
            column.removeAllViews()
            val items = downloads.all().sortedByDescending { it.createdAt }
            if (items.isEmpty()) { column.addView(TextView(context).apply { text = "No downloads yet."; setPadding(dp(8), dp(16), dp(8), dp(16)) }); return }
            items.forEach { record ->
                val progress = downloads.progress(record)
                val row = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(10), dp(8), dp(10)) }
                val label = TextView(context).apply {
                    text = "${record.title}\n${record.url}\n${downloadStatusLabel(progress)}"
                    setTextColor(Color.WHITE); textSize = 13f
                }
                row.addView(label)
                if (progress != null && progress.totalBytes > 0 && progress.status == DownloadManager.STATUS_RUNNING) {
                    row.addView(ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = 100; this.progress = progress.percent
                    })
                    row.addView(TextView(context).apply { text = "${progress.percent}% · ${DownloadPresentationFormatter.formatBytes(progress.downloadedBytes)} / ${DownloadPresentationFormatter.formatBytes(progress.totalBytes)}"; setTextColor(Color.LTGRAY) })
                }
                val actions = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                val open = Button(context).apply { text = "Open"; isAllCaps = false; setOnClickListener { openDownload(record) } }
                val activeTransfer = progress?.status == DownloadManager.STATUS_RUNNING ||
                    progress?.status == DownloadManager.STATUS_PENDING || progress?.status == DownloadManager.STATUS_PAUSED
                val cancel = Button(context).apply {
                    text = if (activeTransfer) "Cancel" else "Remove from list"
                    isAllCaps = false
                    setOnClickListener {
                        if (activeTransfer) {
                            AlertDialog.Builder(context).setTitle("Cancel download?")
                                .setMessage("Nova will re-check the transfer before canceling. If Android completes the download between that check and cancellation, the completed file may also be removed. Keep the download if you cannot risk losing it.")
                                .setPositiveButton("Cancel transfer") { _, _ ->
                                    when (downloads.cancelIfActive(record)) {
                                        DownloadCancelResult.CANCELLED -> Toast.makeText(context, "Download cancelled", Toast.LENGTH_SHORT).show()
                                        DownloadCancelResult.ALREADY_FINISHED -> {
                                            downloads.removeRecord(record)
                                            Toast.makeText(context, "Download had finished; its file was kept", Toast.LENGTH_LONG).show()
                                        }
                                        DownloadCancelResult.STOPPED, DownloadCancelResult.NOT_FOUND -> {
                                            downloads.removeRecord(record)
                                            Toast.makeText(context, "No active transfer was found; the file was not removed", Toast.LENGTH_LONG).show()
                                        }
                                        DownloadCancelResult.STILL_ACTIVE, DownloadCancelResult.UNKNOWN ->
                                            Toast.makeText(context, "Android did not confirm cancellation; the transfer remains in the list", Toast.LENGTH_LONG).show()
                                    }
                                    refresh()
                                }.setNegativeButton("Keep download", null).show()
                        } else {
                            downloads.removeRecord(record)
                            refresh()
                        }
                    }
                }
                actions.addView(open, LinearLayout.LayoutParams(0, dp(42), 1f)); actions.addView(cancel, LinearLayout.LayoutParams(0, dp(42), 1f))
                row.addView(actions); column.addView(row)
                val divider = View(context).apply { setBackgroundColor(Color.DKGRAY) }
                column.addView(divider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
            }
        }
        refresh()
        AlertDialog.Builder(context).setTitle("Downloads").setView(scroll).setPositiveButton("Done", null)
            .setNeutralButton("Refresh", null).show().also { dialog ->
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener { refresh() }
            }
    }

    private fun downloadStatusLabel(progress: DownloadProgress?): String = when (progress?.status) {
        DownloadManager.STATUS_PENDING -> "Queued"
        DownloadManager.STATUS_RUNNING -> "Downloading"
        DownloadManager.STATUS_PAUSED -> "Paused"
        DownloadManager.STATUS_SUCCESSFUL -> "Completed"
        DownloadManager.STATUS_FAILED -> "Failed (reason ${progress.reason})"
        else -> "Status unavailable"
    }
    private fun openDownload(record: DownloadRecord) {
        val uri = downloads.resolveContentUri(record)
        if (uri == null) { Toast.makeText(context, "Download is not complete or file is unavailable", Toast.LENGTH_SHORT).show(); return }
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, context.contentResolver.getType(uri) ?: "*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
            .onFailure { Toast.makeText(context, "No app can open this download", Toast.LENGTH_SHORT).show() }
    }
}

/** Pure download-size formatting shared by browser surfaces. */
internal object DownloadPresentationFormatter {
    fun formatBytes(value: Long): String = when {
        value < 1024 -> "$value B"
        value < 1024 * 1024 -> "%.1f KB".format(value / 1024.0)
        else -> "%.1f MB".format(value / (1024.0 * 1024.0))
    }
}
