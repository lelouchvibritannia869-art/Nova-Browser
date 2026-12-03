package com.nova.browser.data

import android.content.Context
import com.nova.browser.engine.EngineType
import com.nova.browser.engine.NavigationRecord
import org.json.JSONArray
import org.json.JSONObject

/** One URL-keyed store shared by all rendering engines. */
class NavigationHistoryRepository(context: Context) {
    private val preferences = context.getSharedPreferences("nova_navigation_history", Context.MODE_PRIVATE)

    fun record(url: String, title: String = url, engine: EngineType) = synchronized(BROWSER_STATE_LOCK) {
        val rawUrl = url.trim()
        if (NavigationHistoryPolicy.normalizeUrl(rawUrl) == null) return@synchronized
        val entries = readAll().filterNot { it.url == rawUrl }.toMutableList()
        entries.add(0, NavigationRecord(rawUrl, title.take(240).ifBlank { rawUrl }, engine))
        writeAll(entries)
    }

    fun recent(limit: Int = 100): List<NavigationRecord> = synchronized(BROWSER_STATE_LOCK) {
        readAll().take(limit.coerceAtLeast(0))
    }

    fun search(query: String, limit: Int = 200): List<NavigationRecord> = synchronized(BROWSER_STATE_LOCK) {
        val needle = query.trim()
        readAll().asSequence()
            .filter { needle.isEmpty() || it.title.contains(needle, true) || it.url.contains(needle, true) }
            .take(limit.coerceAtLeast(0)).toList()
    }

    fun updateTitle(url: String, title: String, engine: EngineType) = synchronized(BROWSER_STATE_LOCK) {
        val rawUrl = url.trim()
        val normalizedUrl = NavigationHistoryPolicy.normalizeUrl(rawUrl) ?: return@synchronized
        val cleanTitle = title.trim().take(240)
        if (cleanTitle.isEmpty()) return@synchronized
        val entries = readAll().toMutableList()
        val exactIndex = entries.indexOfFirst { it.url == rawUrl }
        val index = if (exactIndex >= 0) exactIndex else entries.indexOfFirst {
            NavigationHistoryPolicy.normalizeUrl(it.url) == normalizedUrl
        }
        if (index < 0) return@synchronized
        entries[index] = entries[index].copy(title = cleanTitle, engine = engine)
        writeAll(entries)
    }

    fun remove(url: String) = synchronized(BROWSER_STATE_LOCK) {
        val rawUrl = url.trim()
        val normalizedUrl = NavigationHistoryPolicy.normalizeUrl(rawUrl) ?: return@synchronized
        val entries = readAll().toMutableList()
        val exactIndex = entries.indexOfFirst { it.url == rawUrl }
        val index = if (exactIndex >= 0) exactIndex else entries.indexOfFirst {
            NavigationHistoryPolicy.normalizeUrl(it.url) == normalizedUrl
        }
        val removedStoredUrl = entries.getOrNull(index)?.url
        if (index >= 0) entries.removeAt(index)
        writeAll(entries, removedUrls = setOfNotNull(rawUrl, normalizedUrl, removedStoredUrl))
    }


    fun removeAll(urls: Collection<String>): Boolean = synchronized(BROWSER_STATE_LOCK) {
        val rawUrls = urls.map { it.trim() }.filter(String::isNotEmpty).toSet()
        val normalizedUrls = rawUrls.mapNotNull(NavigationHistoryPolicy::normalizeUrl).toSet()
        if (rawUrls.isEmpty()) return@synchronized true
        runCatching {
            val entries = readAll().filterNot { entry ->
                entry.url in rawUrls || NavigationHistoryPolicy.normalizeUrl(entry.url) in normalizedUrls
            }
            writeAll(entries, removedUrls = rawUrls + normalizedUrls)
            true
        }.getOrDefault(false)
    }

    fun removeVisitedSince(cutoffMillis: Long): Boolean = synchronized(BROWSER_STATE_LOCK) {
        runCatching {
            val all = readAll()
            val removed = all.filter { it.visitedAt >= cutoffMillis }
            if (removed.isEmpty()) return@runCatching true
            val removedUrls = removed.flatMap { listOf(it.url, NavigationHistoryPolicy.normalizeUrl(it.url).orEmpty()) }.toSet()
            writeAll(all.filterNot { it.visitedAt >= cutoffMillis }, removedUrls = removedUrls)
            true
        }.getOrDefault(false)
    }

    fun clear() = synchronized(BROWSER_STATE_LOCK) { preferences.edit().remove(KEY_HISTORY).commit() }

    fun replaceAll(entries: List<NavigationRecord>) = synchronized(BROWSER_STATE_LOCK) {
        val clean = entries.filter { NavigationHistoryPolicy.normalizeUrl(it.url) != null }
            .distinctBy { it.url }.take(MAX_ITEMS)
        writeAll(clean, replace = true)
    }

    private fun writeAll(entries: List<NavigationRecord>, removedUrls: Set<String> = emptySet(), replace: Boolean = false) {
        val incomingUrls = entries.map { it.url }.toSet()
        val retained = if (replace) emptyList() else readAll().filterNot { it.url in incomingUrls || it.url in removedUrls }
        val merged = (entries.take(MAX_ITEMS) + retained).distinctBy { it.url }.take(MAX_ITEMS)
        val legacyEntries = readLegacyEntries()
        val json = JSONArray()
        merged.forEach { entry ->
            json.put(JSONObject().apply {
                put("url", entry.url); put("title", entry.title); put("engine", entry.engine.name); put("visitedAt", entry.visitedAt)
            })
        }
        legacyEntries.forEach(json::put)
        check(preferences.edit().putString(KEY_HISTORY, json.toString()).commit()) { "Could not save browsing history" }
    }

    private fun readLegacyEntries(): List<JSONObject> {
        val raw = preferences.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            val json = JSONArray(raw)
            buildList {
                for (index in 0 until json.length()) {
                    val item = json.optJSONObject(index) ?: continue
                    if (NavigationHistoryPolicy.normalizeUrl(item.optString("url", "")) == null) add(JSONObject(item.toString()))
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
                    val engine = runCatching { EngineType.valueOf(item.optString("engine", "GECKO")) }.getOrDefault(EngineType.GECKO)
                    add(NavigationRecord(rawUrl, item.optString("title", rawUrl), engine, item.optLong("visitedAt", 0L)))
                }
            }
        }.getOrDefault(emptyList())
    }

    private companion object { const val KEY_HISTORY = "entries"; const val MAX_ITEMS = 2_000 }
}
