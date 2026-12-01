package com.nova.browser.data

import org.json.JSONArray
import org.json.JSONObject

/** Merges browser-only snapshots without replacing either device's distinct recent history. */
object BrowserSyncMergePolicy {
    fun merge(localJson: String, remoteJson: String): String {
        val local = JSONObject(localJson)
        val remote = JSONObject(remoteJson)
        require(local.optInt("version", -1) == remote.optInt("version", -2)) { "Cloud browser snapshot version does not match this Nova version" }
        val deletedBookmarks = mergeStringSets(local.optJSONArray("deletedBookmarks"), remote.optJSONArray("deletedBookmarks"))
        val deletedHistory = mergeStringSets(local.optJSONArray("deletedHistory"), remote.optJSONArray("deletedHistory"))
        val deletedTabs = mergeStringSets(local.optJSONArray("deletedTabs"), remote.optJSONArray("deletedTabs"))
        val bookmarks = filterDeleted(mergeObjects(local.optJSONArray("bookmarks"), remote.optJSONArray("bookmarks"),
            key = { it.optString("url").trim() },
            newer = { a, b -> if (a.optLong("createdAt") >= b.optLong("createdAt")) a else b }, limit = 10_000), deletedBookmarks, 5_000) { it.optString("url").trim() }
        val history = filterDeleted(mergeObjects(local.optJSONArray("history"), remote.optJSONArray("history"),
            key = { it.optString("url") + "\u0000" + it.optLong("visitedAt") },
            newer = { a, b -> if (a.optLong("visitedAt") >= b.optLong("visitedAt")) a else b }, limit = 4_000), deletedHistory, 2_000) {
            it.optString("url") + "\u0000" + it.optLong("visitedAt")
        }
        val tabs = filterDeleted(mergeObjects(local.optJSONArray("tabs"), remote.optJSONArray("tabs"),
            key = { it.optString("id").ifBlank { it.optString("url") } },
            newer = { a, b -> if (a.optLong("lastAccessedAt") >= b.optLong("lastAccessedAt")) a else b }, limit = 100), deletedTabs, 50) {
            it.optString("id").ifBlank { it.optString("url") }
        }
        val tabIds = (0 until tabs.length()).mapNotNull { tabs.optJSONObject(it)?.optString("id") }.toSet()
        val localActive = local.optString("activeTabId")
        val remoteActive = remote.optString("activeTabId")
        val active = when {
            remoteActive in tabIds -> remoteActive
            localActive in tabIds -> localActive
            else -> (0 until tabs.length()).mapNotNull { tabs.optJSONObject(it) }
                .maxByOrNull { it.optLong("lastAccessedAt") }?.optString("id").orEmpty()
        }
        val settings = remote.optJSONObject("settings") ?: local.optJSONObject("settings") ?: JSONObject()
        return JSONObject().put("version", local.getInt("version"))
            .put("bookmarks", bookmarks).put("history", history).put("tabs", tabs)
            .put("deletedBookmarks", toJsonArray(deletedBookmarks))
            .put("deletedHistory", toJsonArray(deletedHistory))
            .put("deletedTabs", toJsonArray(deletedTabs))
            .put("activeTabId", active).put("settings", JSONObject(settings.toString())).toString()
    }

    /** Compare with the last acknowledged cloud snapshot and carry deletions forward in the encrypted payload. */
    fun recordLocalDeletions(baselineJson: String?, latestLocalJson: String): String {
        val latest = JSONObject(latestLocalJson)
        if (baselineJson.isNullOrBlank()) return latest.toString()
        val baseline = JSONObject(baselineJson)
        fun keys(array: JSONArray?, key: (JSONObject) -> String): Set<String> =
            (0 until (array?.length() ?: 0)).mapNotNull { array?.optJSONObject(it)?.let(key) }
                .filter { it.isNotBlank() }.toSet()
        val bookmarkKey: (JSONObject) -> String = { it.optString("url").trim() }
        val historyKey: (JSONObject) -> String = { it.optString("url") + "\u0000" + it.optLong("visitedAt") }
        val tabKey: (JSONObject) -> String = { it.optString("id").ifBlank { it.optString("url") } }
        val deletedBookmarks = mergeStringSets(latest.optJSONArray("deletedBookmarks"), baseline.optJSONArray("deletedBookmarks")) +
            (keys(baseline.optJSONArray("bookmarks"), bookmarkKey) - keys(latest.optJSONArray("bookmarks"), bookmarkKey))
        val deletedHistory = mergeStringSets(latest.optJSONArray("deletedHistory"), baseline.optJSONArray("deletedHistory")) +
            (keys(baseline.optJSONArray("history"), historyKey) - keys(latest.optJSONArray("history"), historyKey))
        val deletedTabs = mergeStringSets(latest.optJSONArray("deletedTabs"), baseline.optJSONArray("deletedTabs")) +
            (keys(baseline.optJSONArray("tabs"), tabKey) - keys(latest.optJSONArray("tabs"), tabKey))
        return latest.put("deletedBookmarks", toJsonArray(deletedBookmarks))
            .put("deletedHistory", toJsonArray(deletedHistory)).put("deletedTabs", toJsonArray(deletedTabs)).toString()
    }

    /** Protect edits made while upload is in flight; remote-only additions remain intact. */
    fun preserveLocalDeletions(baseLocalJson: String, latestLocalJson: String, mergedJson: String): String {
        val base = JSONObject(baseLocalJson)
        val latest = JSONObject(latestLocalJson)
        val merged = JSONObject(mergedJson)
        val bookmarks = withoutDeleted(base.optJSONArray("bookmarks"), latest.optJSONArray("bookmarks"), merged.optJSONArray("bookmarks")) { it.optString("url").trim() }
        val history = withoutDeleted(base.optJSONArray("history"), latest.optJSONArray("history"), merged.optJSONArray("history")) {
            it.optString("url") + "\u0000" + it.optLong("visitedAt")
        }
        val tabs = withoutDeleted(base.optJSONArray("tabs"), latest.optJSONArray("tabs"), merged.optJSONArray("tabs")) {
            it.optString("id").ifBlank { it.optString("url") }
        }
        val activeIds = (0 until tabs.length()).mapNotNull { tabs.optJSONObject(it)?.optString("id") }.toSet()
        val active = merged.optString("activeTabId")
        val nextActive = if (active in activeIds) active else (0 until tabs.length()).mapNotNull { tabs.optJSONObject(it) }
            .maxByOrNull { it.optLong("lastAccessedAt") }?.optString("id").orEmpty()
        return merged.put("bookmarks", bookmarks).put("history", history).put("tabs", tabs)
            .put("activeTabId", nextActive).toString()
    }

    private fun mergeStringSets(first: JSONArray?, second: JSONArray?): Set<String> = linkedSetOf<String>().apply {
        listOfNotNull(first, second).forEach { array ->
            for (index in 0 until array.length()) array.optString(index).takeIf { it.isNotBlank() }?.let { add(it) }
        }
    }

    private fun toJsonArray(values: Set<String>) = JSONArray().apply { values.sorted().forEach { put(it) } }

    private fun filterDeleted(items: JSONArray, deleted: Set<String>, limit: Int, key: (JSONObject) -> String): JSONArray = JSONArray().apply {
        for (index in 0 until items.length()) {
            if (length() >= limit) break
            val item = items.optJSONObject(index) ?: continue
            if (key(item) !in deleted) put(JSONObject(item.toString()))
        }
    }

    private fun withoutDeleted(base: JSONArray?, latest: JSONArray?, merged: JSONArray?, key: (JSONObject) -> String): JSONArray {
        val before = (0 until (base?.length() ?: 0)).mapNotNull { base?.optJSONObject(it)?.let(key) }.filter { it.isNotBlank() }.toSet()
        val after = (0 until (latest?.length() ?: 0)).mapNotNull { latest?.optJSONObject(it)?.let(key) }.filter { it.isNotBlank() }.toSet()
        val deleted = before - after
        return JSONArray().apply {
            for (index in 0 until (merged?.length() ?: 0)) {
                val item = merged?.optJSONObject(index) ?: continue
                if (key(item) !in deleted) put(JSONObject(item.toString()))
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
