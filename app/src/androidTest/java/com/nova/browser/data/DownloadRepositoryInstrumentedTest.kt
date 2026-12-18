package com.nova.browser.data

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DownloadRepositoryInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = context.getSharedPreferences("nova_downloads", Context.MODE_PRIVATE)

    @Before fun clearBefore() { prefs.edit().clear().commit() }
    @After fun clearAfter() { prefs.edit().clear().commit() }

    @Test fun completedContentUriSurvivesRestartAndRemovingHistoryKeepsTheFileUri() {
        val repository = DownloadRepository(context)
        val contentUri = "content://com.nova.browser.test/downloads/42"
        repository.recordCompleted("https://example.com/report.pdf", "report.pdf", contentUri)
        val record = DownloadRepository(context).all().single()
        assertTrue(record.downloadId < 0L)
        assertEquals(DownloadManager.STATUS_SUCCESSFUL, repository.progress(record)?.status)
        assertEquals(Uri.parse(contentUri), repository.resolveContentUri(record))
        repository.removeRecord(record)
        assertTrue(DownloadRepository(context).all().isEmpty())
        assertEquals(Uri.parse(contentUri), repository.resolveContentUri(record))
    }

    @Test fun rejectsNonHttpDownloadTargetsBeforeEnqueue() {
        val repository = DownloadRepository(context)
        assertNull(repository.enqueue("file:///data/data/private", "private"))
        assertNull(repository.enqueue("javascript:alert(1)", "unsafe"))
        assertTrue(repository.all().isEmpty())
    }
}
