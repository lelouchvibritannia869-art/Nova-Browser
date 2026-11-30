package com.nova.browser.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineSnapshotRepositoryInstrumentedTest {
    private fun repository() = OfflineSnapshotRepository(
        ApplicationProvider.getApplicationContext<Context>()
    )

    @Test
    fun archivesAndReplaysMainDocumentAndSubresources() {
        val repo = repository()
        val token = UUID.randomUUID().toString()
        val pageUrl = "https://offline-$token.example/index.html"
        val cssUrl = "https://offline-$token.example/site.css"
        val html = "<html><title>Offline</title><body>snapshot</body></html>".toByteArray()
        val css = "body { color: black; }".toByteArray()

        val record = repo.saveSnapshot(
            pageUrl,
            "Offline test",
            listOf(
                OfflineCapturedResource(pageUrl, "text/html", 200, html),
                OfflineCapturedResource(cssUrl, "text/css", 200, css)
            ),
            complete = true
        )

        assertNotNull(record)
        assertTrue(record!!.isWellFormed())
        assertTrue(record.hasNoKnownGaps)
        assertTrue(repo.verifySnapshot(record.id))

        val page = repo.openResource(record.id, pageUrl)
        assertNotNull(page)
        assertEquals("text/html", page!!.mimeType)
        assertEquals(200, page.statusCode)
        assertArrayEquals(html, page.body.use { it.readBytes() })

        val stylesheet = repo.openResource(record.id, cssUrl)
        assertNotNull(stylesheet)
        assertArrayEquals(css, stylesheet!!.body.use { it.readBytes() })
        assertNull(repo.openResource(record.id, "javascript:alert(1)"))
        assertNull(repo.openResource(record.id, "https://offline-$token.example/missing.js"))
        assertTrue(repo.remove(record.id))
    }

    @Test
    fun refusesUnsafeOrIncompleteMainDocumentArchives() {
        val repo = repository()
        val token = UUID.randomUUID().toString()
        val pageUrl = "https://offline-$token.example/index.html"
        val cssUrl = "https://offline-$token.example/site.css"
        val cssOnly = listOf(OfflineCapturedResource(cssUrl, "text/css", 200, "body{}".toByteArray()))

        assertNull(repo.saveSnapshot("javascript:alert(1)", "unsafe", cssOnly, complete = true))
        assertNull(repo.saveSnapshot(pageUrl, "missing main frame", cssOnly, complete = true))
    }

    @Test
    fun archiveModifiedAfterVerificationIsRejected() {
        val repo = repository()
        val token = UUID.randomUUID().toString()
        val pageUrl = "https://offline-$token.example/index.html"
        val html = "<html>integrity</html>".toByteArray()
        val record = repo.saveSnapshot(
            pageUrl, "Integrity", listOf(OfflineCapturedResource(pageUrl, "text/html", 200, html)), complete = true
        )
        assertNotNull(record)
        val saved = record!!
        assertTrue(repo.verifySnapshot(saved.id))

        val archive = File(saved.archivePath)
        val bytes = archive.readBytes()
        bytes[0] = (bytes[0].toInt() xor 0x01).toByte()
        archive.writeBytes(bytes)
        archive.setLastModified(System.currentTimeMillis() + 5_000L)

        assertNull(repo.openResource(saved.id, pageUrl))
        assertFalse(repo.verifySnapshot(saved.id))
        assertTrue(repo.remove(saved.id))
    }
}
