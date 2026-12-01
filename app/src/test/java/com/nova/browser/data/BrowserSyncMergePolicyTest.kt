package com.nova.browser.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserSyncMergePolicyTest {
    @Test fun mergesBookmarksAndHistoryWithoutOverwritingRemotePrivacySettings() {
        val local = JSONObject().put("version", 1)
            .put("bookmarks", JSONArray().put(JSONObject().put("url", "https://a.example").put("title", "Local old").put("createdAt", 10)))
            .put("history", JSONArray().put(JSONObject().put("url", "https://local.example").put("visitedAt", 30)))
            .put("tabs", JSONArray())
            .put("activeTabId", "")
            .put("settings", JSONObject().put("trackingProtection", false))
        val remote = JSONObject().put("version", 1)
            .put("bookmarks", JSONArray()
                .put(JSONObject().put("url", "https://a.example").put("title", "Remote new").put("createdAt", 20))
                .put(JSONObject().put("url", "https://b.example").put("title", "Remote only").put("createdAt", 15)))
            .put("history", JSONArray().put(JSONObject().put("url", "https://remote.example").put("visitedAt", 40)))
            .put("tabs", JSONArray())
            .put("activeTabId", "")
            .put("settings", JSONObject().put("trackingProtection", true))

        val merged = JSONObject(BrowserSyncMergePolicy.merge(local.toString(), remote.toString()))
        val bookmarks = merged.getJSONArray("bookmarks")
        assertEquals(2, bookmarks.length())
        assertTrue((0 until bookmarks.length()).any { bookmarks.getJSONObject(it).optString("title") == "Remote new" })
        assertEquals(2, merged.getJSONArray("history").length())
        assertTrue(merged.getJSONObject("settings").getBoolean("trackingProtection"))
    }

    @Test fun newerTabStateWinsAndInvalidVersionIsRejected() {
        val local = JSONObject().put("version", 1)
            .put("bookmarks", JSONArray()).put("history", JSONArray())
            .put("tabs", JSONArray().put(JSONObject().put("id", "tab-1").put("url", "https://local.example").put("lastAccessedAt", 10)))
            .put("activeTabId", "tab-1").put("settings", JSONObject())
        val remote = JSONObject().put("version", 1)
            .put("bookmarks", JSONArray()).put("history", JSONArray())
            .put("tabs", JSONArray().put(JSONObject().put("id", "tab-1").put("url", "https://remote.example").put("lastAccessedAt", 20)))
            .put("activeTabId", "tab-1").put("settings", JSONObject())
        val merged = JSONObject(BrowserSyncMergePolicy.merge(local.toString(), remote.toString()))
        assertEquals("https://remote.example", merged.getJSONArray("tabs").getJSONObject(0).getString("url"))
        val unsupported = JSONObject(remote.toString()).put("version", 99)
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            BrowserSyncMergePolicy.merge(local.toString(), unsupported.toString())
        }
    }
    @Test
    fun preservesLocalDeletionsDuringUploadWithoutDroppingRemoteOnlyItems() {
        fun snapshot(bookmarks: JSONArray, history: JSONArray, tabs: JSONArray) = JSONObject()
            .put("version", 1).put("bookmarks", bookmarks).put("history", history)
            .put("tabs", tabs).put("activeTabId", "local-tab").put("settings", JSONObject())

        val localBookmark = JSONObject().put("url", "https://deleted.example").put("createdAt", 10)
        val localHistory = JSONObject().put("url", "https://deleted.example").put("visitedAt", 20)
        val localTab = JSONObject().put("id", "local-tab").put("url", "https://deleted.example").put("lastAccessedAt", 30)
        val remoteOnlyBookmark = JSONObject().put("url", "https://remote-only.example").put("createdAt", 40)
        val before = snapshot(JSONArray().put(localBookmark), JSONArray().put(localHistory), JSONArray().put(localTab))
        val latest = snapshot(JSONArray(), JSONArray(), JSONArray())
        val merged = snapshot(JSONArray().put(localBookmark).put(remoteOnlyBookmark), JSONArray().put(localHistory), JSONArray().put(localTab))

        val result = JSONObject(BrowserSyncMergePolicy.preserveLocalDeletions(before.toString(), latest.toString(), merged.toString()))
        assertEquals(1, result.getJSONArray("bookmarks").length())
        assertEquals("https://remote-only.example", result.getJSONArray("bookmarks").getJSONObject(0).getString("url"))
        assertEquals(0, result.getJSONArray("history").length())
        assertEquals(0, result.getJSONArray("tabs").length())
        assertEquals("", result.getString("activeTabId"))
    }

}
