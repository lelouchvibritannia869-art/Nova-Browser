package com.nova.browser.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class ReadingListEntry(
    val id: String,
    val url: String,
    val title: String,
    val savedAt: Long = System.currentTimeMillis(),
    val isRead: Boolean = false
)

/** Local, Normal-mode-only saved-for-later entries. This repository is never cloud-synced. */
class ReadingListRepository(context: Context) {
    private val preferences = context.getSharedPreferences("nova_reading_list", Context.MODE_PRIVATE)

    fun all(): List<ReadingListEntry> = synchronized(BROWSER_STATE_LOCK) { readEntries() }

    fun search(query: String = "", unreadOnly: Boolean = false): List<ReadingListEntry> = synchronized(BROWSER_STATE_LOCK) {
        readEntries().filter { ReadingListPolicy.matches(it, query, unreadOnly) }
    }

    fun add(url: String, title: String = url): ReadingListEntry? = synchronized(BROWSER_STATE_LOCK) {
        val normalizedUrl = ReadingListPolicy.normalizedUrl(url) ?: return@synchronized null
        val existing = readEntries().firstOrNull { ReadingListPolicy.normalizedUrl(it.url) == normalizedUrl }
        if (existing != null) return@synchronized existing
        val entry = ReadingListEntry(
            id = UUID.randomUUID().toString(),
            url = url.trim(),
            title = title.trim().take(240).ifBlank { url.trim() }
        )
        save((listOf(entry) + readEntries()).take(MAX_ENTRIES))
        entry
    }

    fun setRead(id: String, isRead: Boolean) = synchronized(BROWSER_STATE_LOCK) {
        save(readEntries().map { if (it.id == id) it.copy(isRead = isRead) else it })
    }

    fun remove(id: String) = synchronized(BROWSER_STATE_LOCK) {
        save(readEntries().filterNot { it.id == id })
    }

    private fun readEntries(): List<ReadingListEntry> = runCatching {
        val array = JSONArray(preferences.getString(KEY_ITEMS, "[]"))
        buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val url = item.optString("url").trim()
                if (ReadingListPolicy.normalizedUrl(url) == null) continue
                add(
                    ReadingListEntry(
                        id = item.optString("id").ifBlank { UUID.randomUUID().toString() },
                        url = url,
                        title = item.optString("title").trim().take(240).ifBlank { url },
                        savedAt = item.optLong("savedAt").takeIf { it > 0 } ?: System.currentTimeMillis(),
                        isRead = item.optBoolean("isRead", false)
                    )
                )
            }
        }.distinctBy { ReadingListPolicy.normalizedUrl(it.url) }.take(MAX_ENTRIES)
    }.getOrDefault(emptyList())

    private fun save(entries: List<ReadingListEntry>) {
        val array = JSONArray()
        entries.asSequence()
            .filter { ReadingListPolicy.normalizedUrl(it.url) != null }
            .distinctBy { ReadingListPolicy.normalizedUrl(it.url) }
            .take(MAX_ENTRIES)
            .forEach { entry ->
                array.put(
                    JSONObject()
                        .put("id", entry.id.take(80))
                        .put("url", entry.url.trim())
                        .put("title", entry.title.trim().take(240).ifBlank { entry.url.trim() })
                        .put("savedAt", entry.savedAt)
                        .put("isRead", entry.isRead)
                )
            }
        check(preferences.edit().putString(KEY_ITEMS, array.toString()).commit()) { "Could not save the Reading List" }
    }

    private companion object {
        const val KEY_ITEMS = "items"
        const val MAX_ENTRIES = 5_000
    }
}

internal object ReadingListPolicy {
    fun normalizedUrl(value: String): String? {
        val clean = value.trim()
        if (clean.length > MAX_URL_LENGTH) return null
        return NavigationHistoryPolicy.normalizeUrl(clean)
    }

    fun matches(entry: ReadingListEntry, query: String, unreadOnly: Boolean): Boolean {
        val needle = query.trim()
        return (!unreadOnly || !entry.isRead) &&
            (needle.isEmpty() || entry.title.contains(needle, ignoreCase = true) || entry.url.contains(needle, ignoreCase = true))
    }

    private const val MAX_URL_LENGTH = 8_192
}
