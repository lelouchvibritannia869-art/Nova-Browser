package com.nova.browser.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BookmarkRepositoryInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = context.getSharedPreferences("nova_bookmarks", Context.MODE_PRIVATE)

    @Before fun clearBefore() { prefs.edit().clear().commit() }
    @After fun clearAfter() { prefs.edit().clear().commit() }

    @Test fun foldersSearchRenameAndRemovalSurviveRepositoryRecreation() {
        val repository = BookmarkRepository(context)
        val first = repository.add("https://example.com/alpha", "Alpha page", "Work")
            ?: error("Expected a valid bookmark")
        repository.add("https://example.com/beta", "Beta page", "Personal")
        val duplicate = repository.add("https://example.com/alpha", "Duplicate", "Other")
        assertNotNull(duplicate)
        assertEquals(first.id, duplicate!!.id)
        assertEquals(2, repository.all().size)
        assertEquals(1, repository.search("Alpha", "Work").size)
        repository.moveToFolder(first.id, "Research")
        repository.updateTitle(first.id, "Updated alpha")
        val reopened = BookmarkRepository(context)
        val saved = reopened.all().first { it.id == first.id }
        assertEquals("Research", saved.folder)
        assertEquals("Updated alpha", saved.title)
        assertEquals(1, reopened.search("Updated alpha").size)
        reopened.remove(first.id)
        assertEquals(listOf("Beta page"), BookmarkRepository(context).all().map { it.title })
    }

    @Test fun rejectsUnsafeSchemes() {
        val repository = BookmarkRepository(context)
        assertNull(repository.add("javascript:alert(1)", "Unsafe"))
        assertNull(repository.add("file:///data/data/private", "Private file"))
        assertEquals(0, repository.all().size)
    }
}
