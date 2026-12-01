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

    @Test fun localDeletesDuringUploadAreNotRestoredButRemoteAdditionsRemain() {
        val base = JSONObject().put("version", 1)
            .put("bookmarks", JSONArray().put(JSONObject().put("url", "https://keep.example")).put(JSONObject().put("url", "https://deleted.example")))
            .put("history", JSONArray().put(JSONObject().put("url", "https://keep.example",).put("visitedAt", 1)).put(JSONObject().put("url", "https://deleted.example").put("visitedAt", 2)))
            .put("tabs", JSONArray().put(JSONObject().put("id", "keep-tab").put("url", "https://keep.example")).put(JSONObject().put("id", "closed-tab").put("url", "https://closed.example")))
            .put("activeTabId", "closed-tab").put("settings", JSONObject())
        val latest = JSONObject(base.toString())
            .put("bookmarks", JSONArray().put(JSONObject().put("url", "https://keep.example")))
            .put("history", JSONArray().put(JSONObject().put("url", "https://keep.example").put("visitedAt", 1)))
            .put("tabs", JSONArray().put(JSONObject().put("id", "keep-tab").put("url", "https://keep.example")))
            .put("activeTabId", "keep-tab")
        val merged = JSONObject(base.toString())
            .put("bookmarks", JSONArray().put(JSONObject().put("url", "https://keep.example")).put(JSONObject().put("url", "https://deleted.example")).put(JSONObject().put("url", "https://remote-only.example")))
            .put("history", JSONArray().put(JSONObject().put("url", "https://keep.example").put("visitedAt", 1)).put(JSONObject().put("url", "https://deleted.example").put("visitedAt", 2)).put(JSONObject().put("url", "https://remote-only.example").put("visitedAt", 3)))
            .put("tabs", JSONArray().put(JSONObject().put("id", "keep-tab").put("url", "https://keep.example")).put(JSONObject().put("id", "closed-tab").put("url", "https://closed.example")).put(JSONObject().put("id", "remote-tab").put("url", "https://remote.example")))
        val result = JSONObject(BrowserSyncMergePolicy.preserveLocalDeletions(base.toString(), latest.toString(), merged.toString()))
        assertEquals(2, result.getJSONArray("bookmarks").length())
        assertEquals("https://remote-only.example", result.getJSONArray("bookmarks").getJSONObject(1).getString("url"))
        assertEquals(2, result.getJSONArray("history").length())
        assertEquals(2, result.getJSONArray("tabs").length())
        assertEquals("keep-tab", result.getString("activeTabId"))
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

    @Test fun persistedDeletionMarkersPreventResurrectionAcrossSyncPasses() {
        val baseline = JSONObject().put("version", 1)
            .put("bookmarks", JSONArray().put(JSONObject().put("url", "https://deleted.example")))
            .put("history", JSONArray().put(JSONObject().put("url", "https://deleted.example").put("visitedAt", 10)))
            .put("tabs", JSONArray().put(JSONObject().put("id", "closed-tab").put("url", "https://deleted.example")))
            .put("activeTabId", "closed-tab").put("settings", JSONObject())
        val latestLocal = JSONObject(baseline.toString())
            .put("bookmarks", JSONArray()).put("history", JSONArray()).put("tabs", JSONArray())
            .put("activeTabId", "")
        val withMarkers = JSONObject(BrowserSyncMergePolicy.recordLocalDeletions(baseline.toString(), latestLocal.toString()))
        val staleRemote = JSONObject(baseline.toString())
            .put("bookmarks", JSONArray().put(JSONObject().put("url", "https://deleted.example")).put(JSONObject().put("url", "https://remote-only.example")))
            .put("history", JSONArray().put(JSONObject().put("url", "https://deleted.example").put("visitedAt", 10)).put(JSONObject().put("url", "https://remote-only.example").put("visitedAt", 20)))
            .put("tabs", JSONArray().put(JSONObject().put("id", "closed-tab").put("url", "https://deleted.example")).put(JSONObject().put("id", "remote-tab").put("url", "https://remote-only.example")))
        val firstMerge = JSONObject(BrowserSyncMergePolicy.merge(withMarkers.toString(), staleRemote.toString()))
        assertEquals(1, firstMerge.getJSONArray("bookmarks").length())
        assertEquals("https://remote-only.example", firstMerge.getJSONArray("bookmarks").getJSONObject(0).getString("url"))
        assertEquals(1, firstMerge.getJSONArray("history").length())
        assertEquals(1, firstMerge.getJSONArray("tabs").length())
        val secondMerge = JSONObject(BrowserSyncMergePolicy.merge(firstMerge.toString(), staleRemote.toString()))
        assertEquals(1, secondMerge.getJSONArray("bookmarks").length())
        assertEquals(1, secondMerge.getJSONArray("history").length())
        assertEquals(1, secondMerge.getJSONArray("tabs").length())
    }
}
