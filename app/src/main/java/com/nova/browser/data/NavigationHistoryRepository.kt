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
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        val entries = readAll().filterNot { it.url == url }.toMutableList()
        entries.add(0, NavigationRecord(url, title, engine))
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
    @Synchronized fun remove(url: String) { writeAll(readAll().filterNot { it.url == url }) }
    @Synchronized fun clear() { preferences.edit().remove(KEY_HISTORY).apply() }
    @Synchronized
    fun replaceAll(entries: List<NavigationRecord>) {
        val clean = entries.asSequence().filter { isHttpUrl(it.url) }
            .distinctBy { it.url }.take(MAX_ITEMS).toList()
        writeAll(clean)
    }

    private fun writeAll(entries: List<NavigationRecord>) {
        val json = JSONArray()
        entries.take(MAX_ITEMS).forEach { e -> json.put(JSONObject().put("url", e.url).put("title", e.title)
            .put("engine", e.engine.name).put("visitedAt", e.visitedAt)) }
        preferences.edit().putString(KEY_HISTORY, json.toString()).apply()
    }

    private fun isHttpUrl(value: String): Boolean = runCatching {
        val uri = java.net.URI(value)
        uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank()
    }.getOrDefault(false)

    private fun readAll(): List<NavigationRecord> {
        val raw = preferences.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            val json = JSONArray(raw)
            buildList {
                for (i in 0 until json.length()) {
                    val item = json.getJSONObject(i)
                    val url = item.getString("url")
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
