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
    fun all(): List<Bookmark> = runCatching {
        val array = JSONArray(prefs.getString(KEY_ITEMS, "[]"))
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val url = item.optString("url")
                if (!isHttpUrl(url)) continue
                add(Bookmark(item.optString("id"), url, item.optString("title", url),
                    item.optString("folder", "Bookmarks"), item.optLong("createdAt")))
            }
        }
    }.getOrDefault(emptyList())

    @Synchronized
    fun add(url: String, title: String = url, folder: String = "Bookmarks"): Bookmark? {
        if (!isHttpUrl(url)) return null
        all().firstOrNull { it.url == url }?.let { return it }
        val bookmark = Bookmark(java.util.UUID.randomUUID().toString(), url, title, folder)
        save(all() + bookmark)
        return bookmark
    }

    @Synchronized fun remove(id: String) = save(all().filterNot { it.id == id })

    @Synchronized
    fun updateTitle(id: String, title: String) {
        save(all().map { if (it.id == id) it.copy(title = title) else it })
    }

    private fun save(items: List<Bookmark>) {
        val array = JSONArray()
        items.forEach { item ->
            array.put(JSONObject().put("id", item.id).put("url", item.url)
                .put("title", item.title).put("folder", item.folder).put("createdAt", item.createdAt))
        }
        prefs.edit().putString(KEY_ITEMS, array.toString()).apply()
    }

    private fun isHttpUrl(value: String) = runCatching {
        val uri = java.net.URI(value)
        uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank()
    }.getOrDefault(false)

    private companion object { const val KEY_ITEMS = "items" }
}
