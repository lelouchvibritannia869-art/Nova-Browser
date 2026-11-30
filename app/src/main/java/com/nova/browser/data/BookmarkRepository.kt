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

    @Synchronized
    fun all(): List<Bookmark> = readStored().filter { isHttpUrl(it.url) }

    /** Keep legacy rows on disk even when they are no longer safe to open or sync. */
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

    @Synchronized
    fun add(url: String, title: String = url, folder: String = "Bookmarks"): Bookmark? {
        if (!isHttpUrl(url)) return null
        all().firstOrNull { it.url == url }?.let { return it }
        val cleanFolder = folder.trim().take(80).ifBlank { "Bookmarks" }
        val bookmark = Bookmark(java.util.UUID.randomUUID().toString(), url, title.trim().take(160).ifBlank { url }, cleanFolder)
        save(all() + bookmark)
        return bookmark
    }

    @Synchronized
    fun replaceAll(items: List<Bookmark>) {
        val clean = items.asSequence().filter { isHttpUrl(it.url) }
            .map { it.copy(id = it.id.take(80).ifBlank { java.util.UUID.randomUUID().toString() },
                title = it.title.trim().take(160).ifBlank { it.url },
                folder = it.folder.trim().take(80).ifBlank { "Bookmarks" }) }
            .distinctBy { it.url }.take(5_000).toList()
        save(clean)
    }

    @Synchronized fun remove(id: String) = save(all().filterNot { it.id == id })

    @Synchronized fun search(query: String, folder: String? = null): List<Bookmark> {
        val needle = query.trim()
        return all().filter { b -> (folder.isNullOrBlank() || folder == "All folders" || b.folder == folder) &&
            (needle.isEmpty() || b.title.contains(needle, true) || b.url.contains(needle, true)) }
    }
    @Synchronized fun folders(): List<String> = listOf("All folders") + all().map { it.folder }.distinct().sorted()
    @Synchronized fun moveToFolder(id: String, folder: String) {
        val clean = folder.trim().take(80).ifBlank { "Bookmarks" }
        save(all().map { if (it.id == id) it.copy(folder = clean) else it })
    }

    @Synchronized
    fun updateTitle(id: String, title: String) {
        save(all().map { if (it.id == id) it.copy(title = title) else it })
    }

    private fun save(items: List<Bookmark>) {
        // Preserve older rows that contain URL user-info. They are hidden from all()
        // and excluded from sync, but deleting them during an unrelated edit would
        // make an upgrade silently destructive and prevent rollback recovery.
        val legacyRows = readStored().filterNot { isHttpUrl(it.url) }
        val visibleRows = items.filter { isHttpUrl(it.url) }.distinctBy { it.url }
        val array = JSONArray()
        (visibleRows + legacyRows).forEach { item ->
            array.put(JSONObject().put("id", item.id).put("url", item.url)
                .put("title", item.title).put("folder", item.folder).put("createdAt", item.createdAt))
        }
        prefs.edit().putString(KEY_ITEMS, array.toString()).apply()
    }

    private fun isHttpUrl(value: String): Boolean = NavigationHistoryPolicy.normalizeUrl(value) != null

    private companion object { const val KEY_ITEMS = "items" }
}
