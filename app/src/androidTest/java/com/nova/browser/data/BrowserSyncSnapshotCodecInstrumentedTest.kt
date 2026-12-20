package com.nova.browser.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrowserSyncSnapshotCodecInstrumentedTest {
    private fun codec() = BrowserSyncSnapshotCodec(
        ApplicationProvider.getApplicationContext<Context>()
    )

    @Test
    fun acceptsHttpHistoryBookmarksAndNovaHomeTabs() {
        val snapshot = JSONObject()
            .put("version", 1)
            .put("bookmarks", JSONArray().put(JSONObject().put("url", "https://example.com/bookmark")))
            .put("history", JSONArray().put(JSONObject().put("url", "http://example.com/history")))
            .put("tabs", JSONArray().put(JSONObject().put("url", "nova://home")))
            .toString()
        codec().validateBrowserSnapshot(snapshot)
    }

    @Test
    fun rejectsUnsafeBookmarkAndTabSchemes() {
        val bookmark = JSONObject().put("version", 1)
            .put("bookmarks", JSONArray().put(JSONObject().put("url", "javascript:alert(1)")))
            .toString()
        assertThrows(IllegalArgumentException::class.java) { codec().validateBrowserSnapshot(bookmark) }

        val tab = JSONObject().put("version", 1)
            .put("tabs", JSONArray().put(JSONObject().put("url", "file:///data/data/private")))
            .toString()
        assertThrows(IllegalArgumentException::class.java) { codec().validateBrowserSnapshot(tab) }
    }

    @Test
    fun rejectsSnapshotsOverTabLimit() {
        val tabs = JSONArray()
        repeat(51) { tabs.put(JSONObject().put("url", "https://example.com/$it")) }
        val snapshot = JSONObject().put("version", 1).put("tabs", tabs).toString()
        assertThrows(IllegalArgumentException::class.java) { codec().validateBrowserSnapshot(snapshot) }
    }

    @Test
    fun validatesVaultOriginsAndCredentialBounds() {
        val valid = JSONObject().put("version", 1)
            .put("credentials", JSONArray().put(JSONObject()
                .put("origin", "https://example.com")
                .put("username", "nova-user")
                .put("password", "test-only-password")))
            .toString()
        codec().validateVaultSnapshot(valid)

        val unsafe = JSONObject().put("version", 1)
            .put("credentials", JSONArray().put(JSONObject()
                .put("origin", "javascript:alert(1)")
                .put("username", "nova-user")
                .put("password", "test-only-password")))
            .toString()
        assertThrows(IllegalArgumentException::class.java) { codec().validateVaultSnapshot(unsafe) }

        val legacyHttp = JSONObject().put("version", 1)
            .put("credentials", JSONArray().put(JSONObject()
                .put("origin", "http://example.com")
                .put("username", "nova-user")
                .put("password", "test-only-password")))
            .toString()
        // Older encrypted backups may contain HTTP origins; restore remains compatible.
        codec().validateVaultSnapshot(legacyHttp)
    }
    @Test
    fun rejectsCredentialBearingUrlsInBrowserSnapshots() {
        val bookmark = JSONObject().put("version", 1)
            .put("bookmarks", JSONArray().put(JSONObject().put("url", "https://alice:secret@example.com/")))
            .toString()
        val history = JSONObject().put("version", 1)
            .put("history", JSONArray().put(JSONObject().put("url", "http://alice:secret@example.com/")))
            .toString()
        val tab = JSONObject().put("version", 1)
            .put("tabs", JSONArray().put(JSONObject().put("url", "https://alice:secret@example.com/")))
            .toString()
        listOf(bookmark, history, tab).forEach { snapshot ->
            assertThrows(IllegalArgumentException::class.java) { codec().validateBrowserSnapshot(snapshot) }
        }
    }

    @Test
    fun keepsLegacyCredentialBookmarkOnDiskWhenVisibleBookmarksChange() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("nova_bookmarks", Context.MODE_PRIVATE)
        val legacy = JSONObject().put("id", "legacy").put("url", "https://user:pass@example.com/old")
            .put("title", "Legacy bookmark")
        prefs.edit().clear().putString("items", JSONArray().put(legacy).toString()).commit()

        val repository = BookmarkRepository(context)
        assertTrue(repository.all().isEmpty())
        repository.add("https://safe.example/new", "Safe bookmark")

        val persisted = JSONArray(prefs.getString("items", "[]"))
        assertEquals(2, persisted.length())
        val persistedUrls = (0 until persisted.length()).map { persisted.getJSONObject(it).optString("url") }
        assertTrue(persistedUrls.contains("https://user:pass@example.com/old"))
    }

    @Test
    fun importsAndReadsBackInternationalBookmarkWithEncodedPathCharacters() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("nova_bookmarks", Context.MODE_PRIVATE).edit().clear().commit()
        val urls = setOf(
            "https://bücher.de/a|b?q=1|2",
            "https://my_host.example/path"
        )
        val bookmarks = JSONArray().apply {
            urls.forEach { put(JSONObject().put("url", it)) }
        }
        val snapshot = JSONObject().put("version", 1)
            .put("bookmarks", bookmarks)
            .toString()
        codec().validateBrowserSnapshot(snapshot)
        codec().importBrowserSnapshot(snapshot)
        assertEquals(urls, BookmarkRepository(context).all().map { it.url }.toSet())
    }

}
