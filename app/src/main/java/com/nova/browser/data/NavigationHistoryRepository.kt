package com.nova.browser.data

import android.content.Context
import com.nova.browser.engine.EngineType
import com.nova.browser.engine.NavigationRecord
import org.json.JSONArray
import org.json.JSONObject

/** One URL-keyed store shared by all rendering engines. */
class NavigationHistoryRepository(context: Context) {
    private val preferences = context.getSharedPreferences("nova_navigation_history", Context.MODE_PRIVATE)

    @Synchronized
    fun record(url: String, title: String = url, engine: EngineType) {
        val rawUrl = url.trim()
        if (NavigationHistoryPolicy.normalizeUrl(rawUrl) == null) return
        val entries = readAll().filterNot { it.url == rawUrl }.toMutableList()
        entries.add(0, NavigationRecord(rawUrl, title.take(240).ifBlank { rawUrl }, engine))
        writeAll(entries)
    }

    @Synchronized
    fun recent(limit: Int = 100): List<NavigationRecord> = readAll().take(limit.coerceAtLeast(0))

    @Synchronized
    fun search(query: String, limit: Int = 200): List<NavigationRecord> {
        val needle = query.trim()
        return readAll().asSequence()
            .filter { needle.isEmpty() || it.title.contains(needle, true) || it.url.contains(needle, true) }
            .take(limit.coerceAtLeast(0)).toList()
    }

    @Synchronized
    fun updateTitle(url: String, title: String, engine: EngineType) {
        val rawUrl = url.trim()
        val normalizedUrl = NavigationHistoryPolicy.normalizeUrl(rawUrl) ?: return
        val cleanTitle = title.trim().take(240)
        if (cleanTitle.isEmpty()) return
        val entries = readAll().toMutableList()
        val exactIndex = entries.indexOfFirst { it.url == rawUrl }
        val index = if (exactIndex >= 0) exactIndex else entries.indexOfFirst {
            NavigationHistoryPolicy.normalizeUrl(it.url) == normalizedUrl
        }
        if (index < 0) return
        entries[index] = entries[index].copy(title = cleanTitle, engine = engine)
        writeAll(entries)
    }

    @Synchronized
    fun remove(url: String) {
        val rawUrl = url.trim()
        val normalizedUrl = NavigationHistoryPolicy.normalizeUrl(rawUrl) ?: return
        val entries = readAll().toMutableList()
        val exactIndex = entries.indexOfFirst { it.url == rawUrl }
        val index = if (exactIndex >= 0) exactIndex else entries.indexOfFirst {
            NavigationHistoryPolicy.normalizeUrl(it.url) == normalizedUrl
        }
        if (index >= 0) entries.removeAt(index)
        writeAll(entries)
    }

    @Synchronized
    fun clear() { preferences.edit().remove(KEY_HISTORY).apply() }

    @Synchronized
    fun replaceAll(entries: List<NavigationRecord>) {
        val clean = entries.filter { NavigationHistoryPolicy.normalizeUrl(it.url) != null }
            .distinctBy { it.url }.take(MAX_ITEMS)
        writeAll(clean)
    }

    private fun writeAll(entries: List<NavigationRecord>) {
        val legacyEntries = readLegacyEntries()
        val json = JSONArray()
        // Invalid legacy rows are preserved for rollback/recovery but never consume
        // the visible-history quota. A large legacy set must not stop new visits.
        entries.take(MAX_ITEMS).forEach { entry ->
            json.put(JSONObject().apply {
                put("url", entry.url)
                put("title", entry.title)
                put("engine", entry.engine.name)
                put("visitedAt", entry.visitedAt)
            })
        }
        legacyEntries.forEach(json::put)
        preferences.edit().putString(KEY_HISTORY, json.toString()).apply()
    }

    /** Keep legacy rows that fail current admission rules until the user explicitly clears history. */
    private fun readLegacyEntries(): List<JSONObject> {
        val raw = preferences.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            val json = JSONArray(raw)
            buildList {
                for (index in 0 until json.length()) {
                    val item = json.optJSONObject(index) ?: continue
                    if (NavigationHistoryPolicy.normalizeUrl(item.optString("url", "")) == null) {
                        add(JSONObject(item.toString()))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun readAll(): List<NavigationRecord> {
        val raw = preferences.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            val json = JSONArray(raw)
            buildList {
                for (index in 0 until json.length()) {
                    val item = json.optJSONObject(index) ?: continue
                    val rawUrl = item.optString("url", "")
                    if (NavigationHistoryPolicy.normalizeUrl(rawUrl) == null) continue
                    val engine = runCatching { EngineType.valueOf(item.optString("engine", "GECKO")) }
                        .getOrDefault(EngineType.GECKO)
                    add(NavigationRecord(rawUrl, item.optString("title", rawUrl), engine, item.optLong("visitedAt", 0L)))
                }
            }
        }.getOrDefault(emptyList())
    }

    private companion object {
        const val KEY_HISTORY = "entries"
        const val MAX_ITEMS = 2_000
    }
}
