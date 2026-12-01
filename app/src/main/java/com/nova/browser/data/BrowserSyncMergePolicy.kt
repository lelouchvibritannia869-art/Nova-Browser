package com.nova.browser.data

import org.json.JSONArray
import org.json.JSONObject

/** Merges browser-only snapshots without replacing either device's distinct recent history. */
object BrowserSyncMergePolicy {
    fun merge(localJson: String, remoteJson: String): String {
        val local = JSONObject(localJson)
        val remote = JSONObject(remoteJson)
        require(local.optInt("version", -1) == remote.optInt("version", -2)) { "Cloud browser snapshot version does not match this Nova version" }
        val bookmarks = mergeObjects(local.optJSONArray("bookmarks"), remote.optJSONArray("bookmarks"),
            key = { it.optString("url").trim() },
            newer = { a, b -> if (a.optLong("createdAt") >= b.optLong("createdAt")) a else b }, limit = 5_000)
        val history = mergeObjects(local.optJSONArray("history"), remote.optJSONArray("history"),
            key = { it.optString("url") + "\u0000" + it.optLong("visitedAt") },
            newer = { a, b -> if (a.optLong("visitedAt") >= b.optLong("visitedAt")) a else b }, limit = 2_000)
        val tabs = mergeObjects(local.optJSONArray("tabs"), remote.optJSONArray("tabs"),
            key = { it.optString("id").ifBlank { it.optString("url") } },
            newer = { a, b -> if (a.optLong("lastAccessedAt") >= b.optLong("lastAccessedAt")) a else b }, limit = 50)
        val tabIds = (0 until tabs.length()).mapNotNull { tabs.optJSONObject(it)?.optString("id") }.toSet()
        val localActive = local.optString("activeTabId")
        val remoteActive = remote.optString("activeTabId")
        val active = when {
            remoteActive in tabIds -> remoteActive
            localActive in tabIds -> localActive
            else -> (0 until tabs.length()).mapNotNull { tabs.optJSONObject(it) }
                .maxByOrNull { it.optLong("lastAccessedAt") }?.optString("id").orEmpty()
        }
        // Keep remote settings canonical; a periodic worker must not ping-pong per-device privacy choices.
        val settings = remote.optJSONObject("settings") ?: local.optJSONObject("settings") ?: JSONObject()
        return JSONObject().put("version", local.getInt("version"))
            .put("bookmarks", bookmarks).put("history", history).put("tabs", tabs)
            .put("activeTabId", active).put("settings", JSONObject(settings.toString())).toString()
    }


    /**
     * Reconciles a local edit that happened while a cloud upload was in flight.
     * Items present in the pre-upload local snapshot but absent from the latest
     * local snapshot were explicitly deleted locally. Remove only those keys;
     * remote-only additions are not mistaken for local deletions.
     */
    fun preserveLocalDeletions(preUploadLocalJson: String, latestLocalJson: String, mergedJson: String): String {
        val before = JSONObject(preUploadLocalJson)
        val latest = JSONObject(latestLocalJson)
        val result = JSONObject(mergedJson)
        val specs = listOf(
            Triple("bookmarks", { item: JSONObject -> item.optString("url").trim() }, 5_000),
            Triple("history", { item: JSONObject -> item.optString("url") + "\u0000" + item.optLong("visitedAt") }, 2_000),
            Triple("tabs", { item: JSONObject -> item.optString("id").ifBlank { item.optString("url") } }, 50)
        )
        specs.forEach { (field, keyOf, _) ->
            val beforeKeys = keys(before.optJSONArray(field), keyOf)
            val latestKeys = keys(latest.optJSONArray(field), keyOf)
            val deletedDuringUpload = beforeKeys - latestKeys
            if (deletedDuringUpload.isNotEmpty()) {
                val source = result.optJSONArray(field) ?: JSONArray()
                val kept = JSONArray()
                for (index in 0 until source.length()) {
                    val item = source.optJSONObject(index) ?: continue
                    if (keyOf(item) !in deletedDuringUpload) kept.put(item)
                }
                result.put(field, kept)
            }
        }
        val remainingTabIds = keys(result.optJSONArray("tabs")) { it.optString("id") }
        val activeId = result.optString("activeTabId")
        if (activeId.isNotBlank() && activeId !in remainingTabIds) {
            val tabs = result.optJSONArray("tabs") ?: JSONArray()
            val fallback = (0 until tabs.length()).mapNotNull { tabs.optJSONObject(it) }
                .maxByOrNull { it.optLong("lastAccessedAt") }?.optString("id").orEmpty()
            result.put("activeTabId", fallback)
        }
        return result.toString()
    }

    private fun keys(array: JSONArray?, keyOf: (JSONObject) -> String): Set<String> {
        if (array == null) return emptySet()
        return buildSet {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                keyOf(item).takeIf { it.isNotBlank() }?.let(::add)
            }
        }
    }

    private fun mergeObjects(
        local: JSONArray?, remote: JSONArray?, key: (JSONObject) -> String,
        newer: (JSONObject, JSONObject) -> JSONObject, limit: Int
    ): JSONArray {
        val merged = linkedMapOf<String, JSONObject>()
        listOfNotNull(local, remote).forEach { array ->
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val id = key(item).takeIf { it.isNotBlank() } ?: continue
                val previous = merged[id]
                merged[id] = if (previous == null) JSONObject(item.toString()) else JSONObject(newer(previous, item).toString())
            }
        }
        val values = merged.values.toList().sortedByDescending {
            maxOf(it.optLong("visitedAt"), it.optLong("createdAt"), it.optLong("lastAccessedAt"))
        }.take(limit)
        return JSONArray().apply { values.forEach { put(it) } }
    }
}
