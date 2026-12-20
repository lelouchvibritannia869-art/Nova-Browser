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
    fun savesOfflineArchiveLargerThanFormerTwentyFourMegabyteCeiling() {
        val repo = repository()
        val pageUrl = "https://offline-${UUID.randomUUID()}.example/large.html"
        val body = ByteArray(25 * 1024 * 1024).also { java.util.Random(0x2048L).nextBytes(it) }
        val record = repo.saveSnapshot(
            pageUrl,
            "Large offline page",
            listOf(OfflineCapturedResource(pageUrl, "text/html", 200, body)),
            complete = true
        )

        assertNotNull(record)
        assertTrue(record!!.byteCount > 24L * 1024L * 1024L)
        assertTrue(repo.verifySnapshot(record.id))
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
    @Test
    fun ignoresMetadataPointingOutsideTheManagedArchiveDirectory() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val outside = File(context.filesDir, "not-a-nova-archive.novaarchive").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val id = UUID.randomUUID().toString()
        val record = org.json.JSONObject()
            .put("id", id)
            .put("originalUrl", "https://example.com/")
            .put("title", "Untrusted metadata")
            .put("archivePath", outside.absolutePath)
            .put("sha256", "0".repeat(64))
            .put("createdAt", System.currentTimeMillis())
            .put("byteCount", outside.length())
            .put("resourceCount", 1)
            .put("hasNoKnownGaps", false)
        context.getSharedPreferences("nova_offline_snapshots", Context.MODE_PRIVATE)
            .edit().putString("items", org.json.JSONArray().put(record).toString()).commit()

        assertTrue(repository().all().isEmpty())
        assertTrue(outside.exists())
        outside.delete()
    }

}
