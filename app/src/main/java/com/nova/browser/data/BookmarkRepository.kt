package com.nova.browser.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Bookmark(
    val id: String,
    val url: String,
    val title: String,
    val folder: String = "Bookmarks",
    val createdAt: Long = System.currentTimeMillis()
)

class BookmarkRepository(context: Context) {
    private val prefs = context.getSharedPreferences("nova_bookmarks", Context.MODE_PRIVATE)

    fun all(): List<Bookmark> = synchronized(BROWSER_STATE_LOCK) { readStored().filter { isHttpUrl(it.url) } }

    private fun readStored(): List<Bookmark> = runCatching {
        val array = JSONArray(prefs.getString(KEY_ITEMS, "[]"))
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val url = item.optString("url")
                if (url.isBlank()) continue
                add(Bookmark(item.optString("id"), url, item.optString("title", url),
                    item.optString("folder", "Bookmarks"), item.optLong("createdAt")))
            }
        }
    }.getOrDefault(emptyList())

    fun add(url: String, title: String = url, folder: String = "Bookmarks"): Bookmark? = synchronized(BROWSER_STATE_LOCK) {
        if (!isHttpUrl(url)) return@synchronized null
        all().firstOrNull { it.url == url }?.let { return@synchronized it }
        val cleanFolder = folder.trim().take(80).ifBlank { "Bookmarks" }
        val bookmark = Bookmark(java.util.UUID.randomUUID().toString(), url, title.trim().take(160).ifBlank { url }, cleanFolder)
        save(all() + bookmark)
        bookmark
    }

    fun replaceAll(items: List<Bookmark>) = synchronized(BROWSER_STATE_LOCK) {
        val clean = items.asSequence().filter { isHttpUrl(it.url) }
            .map { it.copy(id = it.id.take(80).ifBlank { java.util.UUID.randomUUID().toString() },
                title = it.title.trim().take(160).ifBlank { it.url },
                folder = it.folder.trim().take(80).ifBlank { "Bookmarks" }) }
            .distinctBy { it.url }.take(5_000).toList()
        save(clean, replace = true)
    }

    fun remove(id: String) = synchronized(BROWSER_STATE_LOCK) {
        val removedUrl = all().firstOrNull { it.id == id }?.url
        save(all().filterNot { it.id == id }, removedUrls = setOfNotNull(removedUrl))
    }

    fun search(query: String, folder: String? = null): List<Bookmark> {
        val needle = query.trim()
        return all().filter { b -> (folder.isNullOrBlank() || folder == "All folders" || b.folder == folder) &&
            (needle.isEmpty() || b.title.contains(needle, true) || b.url.contains(needle, true)) }
    }
    fun folders(): List<String> = listOf("All folders") + all().map { it.folder }.distinct().sorted()

    fun moveToFolder(id: String, folder: String) = synchronized(BROWSER_STATE_LOCK) {
        val clean = folder.trim().take(80).ifBlank { "Bookmarks" }
        save(all().map { if (it.id == id) it.copy(folder = clean) else it })
    }

    fun updateTitle(id: String, title: String) = synchronized(BROWSER_STATE_LOCK) {
        save(all().map { if (it.id == id) it.copy(title = title) else it })
    }

    private fun save(items: List<Bookmark>, removedUrls: Set<String> = emptySet(), replace: Boolean = false) {
        val visibleRows = items.filter { isHttpUrl(it.url) }.distinctBy { it.url }
        val incomingUrls = visibleRows.map { it.url }.toSet()
        val currentRows = if (replace) emptyList() else readStored().filter { isHttpUrl(it.url) && it.url !in incomingUrls && it.url !in removedUrls }
        val legacyRows = readStored().filterNot { isHttpUrl(it.url) }
        val array = JSONArray()
        (visibleRows + currentRows + legacyRows).forEach { item ->
            array.put(JSONObject().put("id", item.id).put("url", item.url)
                .put("title", item.title).put("folder", item.folder).put("createdAt", item.createdAt))
        }
        check(prefs.edit().putString(KEY_ITEMS, array.toString()).commit()) { "Could not save bookmarks" }
    }

    private fun isHttpUrl(value: String): Boolean = NavigationHistoryPolicy.normalizeUrl(value) != null
    private companion object { const val KEY_ITEMS = "items" }
}
