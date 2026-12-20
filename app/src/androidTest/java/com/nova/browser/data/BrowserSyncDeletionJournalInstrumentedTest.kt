package com.nova.browser.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrowserSyncDeletionJournalInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = context.getSharedPreferences("nova_sync_deletion_journal", Context.MODE_PRIVATE)

    @Before fun clearBefore() { prefs.edit().clear().commit() }
    @After fun clearAfter() { prefs.edit().clear().commit() }

    @Test fun baselineSurvivesRepositoryRecreationAndStoresOnlyFingerprints() {
        val baseline = JSONObject().put("version", 1)
            .put("bookmarks", JSONArray().put(JSONObject().put("url", "https://secret.example/bookmark")))
            .put("history", JSONArray().put(JSONObject().put("url", "https://secret.example/history").put("visitedAt", 1)))
            .put("tabs", JSONArray().put(JSONObject().put("id", "secret-tab").put("url", "https://secret.example/tab")))
            .put("activeTabId", "secret-tab").put("settings", JSONObject())
        val latest = JSONObject(baseline.toString())
            .put("bookmarks", JSONArray()).put("history", JSONArray()).put("tabs", JSONArray())
            .put("activeTabId", "")
        BrowserSyncDeletionJournal(context, "test-account-a").acknowledge(baseline.toString())
        val storedValues = prefs.all.values.filterIsInstance<String>().joinToString(" ")
        assertFalse(storedValues.contains("secret.example"))
        val reopened = BrowserSyncDeletionJournal(context, "test-account-a")
        val deleted = reopened.deletedSinceAcknowledged(latest.toString())
        assertEquals(1, deleted.bookmarks.size)
        assertEquals(1, deleted.history.size)
        assertEquals(1, deleted.tabs.size)
        val other = BrowserSyncDeletionJournal(context, "test-account-b").deletedSinceAcknowledged(latest.toString())
        assertTrue(other.bookmarks.isEmpty())
        assertTrue(other.history.isEmpty())
        assertTrue(other.tabs.isEmpty())
    }
}
