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
        val normalizedUrl = NavigationHistoryPolicy.normalizeUrl(url) ?: return
        val entries = readAll().filterNot { it.url == normalizedUrl }.toMutableList()
        entries.add(0, NavigationRecord(normalizedUrl, title.take(240).ifBlank { normalizedUrl }, engine))
        val json = JSONArray()
        entries.take(MAX_ITEMS).forEach { entry ->
            json.put(JSONObject().apply {
                put("url", entry.url)
                put("title", entry.title)
                put("engine", entry.engine.name)
                put("visitedAt", entry.visitedAt)
            })
        }
        preferences.edit().putString(KEY_HISTORY, json.toString()).apply()
    }

    @Synchronized
    fun recent(limit: Int = 100): List<NavigationRecord> = readAll().take(limit.coerceAtLeast(0))

    @Synchronized fun search(query: String, limit: Int = 200): List<NavigationRecord> {
        val needle = query.trim()
        return readAll().asSequence().filter { needle.isEmpty() || it.title.contains(needle, true) || it.url.contains(needle, true) }
            .take(limit.coerceAtLeast(0)).toList()
    }
    @Synchronized fun updateTitle(url: String, title: String, engine: EngineType) {
        val normalizedUrl = NavigationHistoryPolicy.normalizeUrl(url) ?: return
        val cleanTitle = title.trim().take(240)
        if (cleanTitle.isEmpty()) return
        val entries = readAll().toMutableList()
        val index = entries.indexOfFirst { it.url == normalizedUrl }
        if (index < 0) return
        entries[index] = entries[index].copy(title = cleanTitle, engine = engine)
        writeAll(entries)
    }

    @Synchronized fun remove(url: String) {
        val normalizedUrl = NavigationHistoryPolicy.normalizeUrl(url) ?: return
        writeAll(readAll().filterNot { it.url == normalizedUrl })
    }
    @Synchronized fun clear() { preferences.edit().remove(KEY_HISTORY).apply() }
    @Synchronized
    fun replaceAll(entries: List<NavigationRecord>) {
        val clean = entries.mapNotNull { entry ->
            NavigationHistoryPolicy.normalizeUrl(entry.url)?.let { entry.copy(url = it) }
        }.distinctBy { it.url }.take(MAX_ITEMS)
        writeAll(clean)
    }

    private fun writeAll(entries: List<NavigationRecord>) {
        val json = JSONArray()
        entries.take(MAX_ITEMS).forEach { e -> json.put(JSONObject().put("url", e.url).put("title", e.title)
            .put("engine", e.engine.name).put("visitedAt", e.visitedAt)) }
        preferences.edit().putString(KEY_HISTORY, json.toString()).apply()
    }

    private fun readAll(): List<NavigationRecord> {
        val raw = preferences.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            val json = JSONArray(raw)
            buildList {
                for (i in 0 until json.length()) {
                    val item = json.getJSONObject(i)
                    val url = NavigationHistoryPolicy.normalizeUrl(item.getString("url")) ?: continue
                    val engine = runCatching { EngineType.valueOf(item.optString("engine", "GECKO")) }
                        .getOrDefault(EngineType.GECKO)
                    add(NavigationRecord(url, item.optString("title", url), engine, item.optLong("visitedAt", 0L)))
                }
            }
        }.getOrDefault(emptyList())
    }

    private companion object {
        const val KEY_HISTORY = "entries"
        const val MAX_ITEMS = 2_000
    }
}
