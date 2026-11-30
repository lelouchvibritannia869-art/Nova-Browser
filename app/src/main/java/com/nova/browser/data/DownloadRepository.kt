package com.nova.browser.data

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject

data class DownloadProgress(val status: Int, val downloadedBytes: Long, val totalBytes: Long, val reason: Int = 0) {
    val percent: Int get() = if (totalBytes <= 0L) 0 else ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
}

enum class DownloadCancelResult { CANCELLED, ALREADY_FINISHED, STOPPED, NOT_FOUND, STILL_ACTIVE, UNKNOWN }

data class DownloadRecord(
    val downloadId: Long,
    val url: String,
    val title: String,
    val createdAt: Long = System.currentTimeMillis(),
    val contentUri: String? = null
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
                    .put("title", it.title).put("createdAt", it.createdAt)
                    .put("contentUri", it.contentUri))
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
                    item.optString("title"), item.optLong("createdAt"),
                    item.optString("contentUri").takeIf { value -> value.isNotBlank() }))
            }
        }
    }.getOrDefault(emptyList())

    @Synchronized
    fun recordCompleted(url: String, title: String, contentUri: String) {
        val record = DownloadRecord(-System.currentTimeMillis(), url, title,
            System.currentTimeMillis(), contentUri)
        val array = JSONArray()
        (all() + record).takeLast(200).forEach {
            array.put(JSONObject().put("id", it.downloadId).put("url", it.url)
                .put("title", it.title).put("createdAt", it.createdAt)
                .put("contentUri", it.contentUri))
        }
        prefs.edit().putString(KEY_ITEMS, array.toString()).apply()
    }

    fun query(downloadId: Long) = DownloadManager.Query().setFilterById(downloadId)

    fun progress(record: DownloadRecord): DownloadProgress? {
        if (record.contentUri != null || record.downloadId < 0L) return DownloadProgress(DownloadManager.STATUS_SUCCESSFUL, 0L, 0L)
        if (record.downloadId <= 0L) return null
        return runCatching { manager.query(query(record.downloadId)).use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            fun long(name: String): Long { val i = cursor.getColumnIndex(name); return if (i >= 0) cursor.getLong(i) else 0L }
            fun int(name: String): Int { val i = cursor.getColumnIndex(name); return if (i >= 0) cursor.getInt(i) else 0 }
            DownloadProgress(int(DownloadManager.COLUMN_STATUS), long(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
                long(DownloadManager.COLUMN_TOTAL_SIZE_BYTES), int(DownloadManager.COLUMN_REASON))
        } }.getOrNull()
    }
    /** Re-check status immediately before cancellation; never remove an already completed file. */
    @Synchronized fun cancelIfActive(record: DownloadRecord): DownloadCancelResult {
        if (record.downloadId <= 0L) return DownloadCancelResult.NOT_FOUND
        val latestStatus = progress(record)?.status ?: return DownloadCancelResult.UNKNOWN
        if (latestStatus == DownloadManager.STATUS_SUCCESSFUL) return DownloadCancelResult.ALREADY_FINISHED
        if (latestStatus !in setOf(DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PAUSED)) {
            return DownloadCancelResult.STOPPED
        }
        val removed: Long = runCatching { manager.remove(record.downloadId).toLong() }.getOrDefault(0L)
        if (removed > 0L) {
            persist(all().filterNot { it.downloadId == record.downloadId })
            return DownloadCancelResult.CANCELLED
        }
        // A zero-row removal is ambiguous: re-query rather than hiding a transfer
        // that may still be running or deleting a file that just completed.
        return when (progress(record)?.status) {
            DownloadManager.STATUS_SUCCESSFUL -> DownloadCancelResult.ALREADY_FINISHED
            DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PAUSED -> DownloadCancelResult.STILL_ACTIVE
            null -> DownloadCancelResult.UNKNOWN
            else -> DownloadCancelResult.STOPPED
        }
    }
    /** Remove only the in-app list entry; the completed file remains in Downloads. */
    @Synchronized fun removeRecord(record: DownloadRecord) {
        persist(all().filterNot { it.downloadId == record.downloadId })
    }
    private fun persist(records: List<DownloadRecord>) {
        val array = JSONArray()
        records.takeLast(200).forEach { item -> array.put(JSONObject().put("id", item.downloadId).put("url", item.url)
            .put("title", item.title).put("createdAt", item.createdAt).put("contentUri", item.contentUri)) }
        prefs.edit().putString(KEY_ITEMS, array.toString()).apply()
    }

    /** Returns the stored URI or resolves a completed DownloadManager row by its ID. */
    fun resolveContentUri(record: DownloadRecord): Uri? {
        record.contentUri?.takeIf { it.isNotBlank() }?.let { stored ->
            return runCatching { Uri.parse(stored) }.getOrNull()
        }
        if (record.downloadId <= 0L) return null
        val status = runCatching {
            manager.query(query(record.downloadId)).use { cursor ->
                if (!cursor.moveToFirst()) null
                else cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            }
        }.getOrNull() ?: return null
        if (status != DownloadManager.STATUS_SUCCESSFUL) return null
        return runCatching { manager.getUriForDownloadedFile(record.downloadId) }.getOrNull()
    }

    private fun safeFileName(value: String) =
        value.replace(Regex("[^A-Za-z0-9._-]"), "_").take(100).ifBlank { "nova-download" }

    private companion object { const val KEY_ITEMS = "items" }
}
