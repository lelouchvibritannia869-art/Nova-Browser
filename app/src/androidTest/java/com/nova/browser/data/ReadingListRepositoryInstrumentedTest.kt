package com.nova.browser.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReadingListRepositoryInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = context.getSharedPreferences("nova_reading_list", Context.MODE_PRIVATE)

    @Before fun clearBefore() { prefs.edit().clear().commit() }
    @After fun clearAfter() { prefs.edit().clear().commit() }

    @Test fun savesSearchesReadStateAndRemovalAcrossRepositoryRecreation() {
        val repository = ReadingListRepository(context)
        val first = repository.add("https://example.com/article", "Nova article")
            ?: error("Expected a valid Reading List entry")
        repository.add("https://example.com/guide", "Browser guide")
        assertEquals(2, repository.all().size)
        assertEquals(first.id, repository.add(first.url, "Duplicate")?.id)
        repository.setRead(first.id, true)
        val reopened = ReadingListRepository(context)
        assertTrue(reopened.all().first { it.id == first.id }.isRead)
        assertEquals(1, reopened.search("Nova").size)
        assertFalse(reopened.search(unreadOnly = true).any { it.id == first.id })
        assertEquals(1, reopened.search("guide", unreadOnly = true).size)
        reopened.remove(first.id)
        assertEquals(listOf("Browser guide"), ReadingListRepository(context).all().map { it.title })
    }

    @Test fun rejectsUnsafeSchemes() {
        assertNull(ReadingListRepository(context).add("javascript:alert(1)", "Unsafe"))
        assertTrue(ReadingListRepository(context).all().isEmpty())
    }
}
