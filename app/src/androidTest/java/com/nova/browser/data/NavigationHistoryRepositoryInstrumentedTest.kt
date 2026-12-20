package com.nova.browser.data

import android.content.Context
import com.nova.browser.engine.EngineType
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NavigationHistoryRepositoryInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val preferences = context.getSharedPreferences("nova_navigation_history", Context.MODE_PRIVATE)

    @Before fun clearBefore() { preferences.edit().clear().commit() }
    @After fun clearAfter() { preferences.edit().clear().commit() }

    @Test fun recordingPreservesLegacyRowsAndOriginalValidUrls() {
        val legacyUrl = "https://bad host.example/old"
        val originalUrl = "https://bücher.de/a|b?q=1|2"
        val initial = JSONArray()
            .put(JSONObject().put("url", legacyUrl).put("title", "Legacy row").put("engine", "GECKO").put("visitedAt", 1L))
            .put(JSONObject().put("url", originalUrl).put("title", "Original URL").put("engine", "GECKO").put("visitedAt", 2L))
        preferences.edit().putString("entries", initial.toString()).commit()

        val repository = NavigationHistoryRepository(context)
        assertEquals(originalUrl, repository.recent().single().url)
        repository.record("https://new.example/path", "New page", EngineType.CEFRIUM)

        val stored = JSONArray(preferences.getString("entries", "[]"))
        val storedUrls = (0 until stored.length()).map { stored.getJSONObject(it).optString("url") }
        assertTrue(storedUrls.contains(legacyUrl))
        assertTrue(storedUrls.contains(originalUrl))
        assertEquals(2, repository.recent().size)
    }
    @Test fun largeLegacySetDoesNotConsumeVisibleHistoryBudget() {
        val legacy = JSONArray()
        repeat(2_001) { index ->
            legacy.put(JSONObject().put("url", "https://legacy invalid host $index.example/")
                .put("title", "Legacy $index").put("engine", "GECKO").put("visitedAt", index.toLong()))
        }
        preferences.edit().putString("entries", legacy.toString()).commit()

        val repository = NavigationHistoryRepository(context)
        repository.record("https://fresh.example/", "Fresh page", EngineType.CEFRIUM)

        assertEquals("https://fresh.example/", repository.recent().first().url)
        assertEquals(1, repository.recent().size)
        val stored = JSONArray(preferences.getString("entries", "[]"))
        assertTrue(stored.length() >= 2_002)
    }

}
