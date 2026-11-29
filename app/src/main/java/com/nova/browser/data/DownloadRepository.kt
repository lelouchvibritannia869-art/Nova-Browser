package com.nova.browser.data

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject

data class DownloadRecord(
    val downloadId: Long,
    val url: String,
    val title: String,
    val createdAt: Long = System.currentTimeMillis()
)

class DownloadRepository(private val context: Context) {
    private val prefs = context.getSharedPreferences("nova_downloads", Context.MODE_PRIVATE)
    private val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    @Synchronized
    fun enqueue(url: String, title: String): Long? {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        if (uri.scheme !in setOf("http", "https") || uri.host.isNullOrBlank()) return null
        return runCatching {
            val request = DownloadManager.Request(uri)
                .setTitle(title.ifBlank { uri.lastPathSegment ?: uri.host ?: "Download" })
                .setDescription("Downloading with Nova")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,
                    safeFileName(title.ifBlank { uri.lastPathSegment ?: "nova-download" }))
            val id = manager.enqueue(request)
            val array = JSONArray()
            (all() + DownloadRecord(id, uri.toString(), title)).forEach {
                array.put(JSONObject().put("id", it.downloadId).put("url", it.url)
                    .put("title", it.title).put("createdAt", it.createdAt))
            }
            prefs.edit().putString(KEY_ITEMS, array.toString()).apply()
            id
        }.getOrNull()
    }

    fun all(): List<DownloadRecord> = runCatching {
        val array = JSONArray(prefs.getString(KEY_ITEMS, "[]"))
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                add(DownloadRecord(item.optLong("id"), item.optString("url"),
                    item.optString("title"), item.optLong("createdAt")))
            }
        }
    }.getOrDefault(emptyList())

    fun query(downloadId: Long) = DownloadManager.Query().setFilterById(downloadId)

    private fun safeFileName(value: String) =
        value.replace(Regex("[^A-Za-z0-9._-]"), "_").take(100).ifBlank { "nova-download" }

    private companion object { const val KEY_ITEMS = "items" }
}
