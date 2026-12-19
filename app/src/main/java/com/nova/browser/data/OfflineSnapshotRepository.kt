package com.nova.browser.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.net.URI
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Stores integrity-checked GET resources; archives never enter cloud sync. */
class OfflineSnapshotRepository(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("nova_offline_snapshots", Context.MODE_PRIVATE)
    private val directory = File(appContext.filesDir, "offline-snapshots").apply { mkdirs() }
    private val verifiedIds = ConcurrentHashMap<String, VerifiedArchive>()

    @Synchronized
    fun saveSnapshot(
        originalUrl: String,
        title: String,
        resources: Collection<OfflineCapturedResource>,
        complete: Boolean
    ): OfflineSnapshotRecord? {
        val pageUrl = normalizeUrl(originalUrl) ?: return null
        val unique = resources.asSequence()
            .mapNotNull { item -> normalizeUrl(item.url)?.let { it to item.copy(url = it) } }
            .filter { (_, item) -> OfflineSnapshotPolicy.isSuccessfulResourceStatus(item.statusCode) }
            .distinctBy { it.first }
            .toList()
        if (unique.none { it.first == pageUrl } || unique.isEmpty() || unique.size > MAX_ARCHIVE_RESOURCES) return null
        val totalBytes = unique.sumOf { it.second.body.size.toLong() }
        if (totalBytes > MAX_ARCHIVE_BYTES) return null

        val id = UUID.randomUUID().toString()
        val target = File(directory, "$id.novaarchive")
        val temporary = File(directory, "$id.tmp")
        val manifest = JSONArray()
        return runCatching {
            ZipOutputStream(FileOutputStream(temporary)).use { zip ->
                unique.forEach { pair ->
                    val (url, resource) = pair
                    val entryName = "resources/${sha256(url.toByteArray(Charsets.UTF_8))}"
                    zip.putNextEntry(ZipEntry(entryName))
                    zip.write(resource.body)
                    zip.closeEntry()
                    manifest.put(JSONObject()
                        .put("url", url)
                        .put("entry", entryName)
                        .put("mimeType", resource.mimeType.ifBlank { "application/octet-stream" })
                        .put("statusCode", resource.statusCode)
                        .put("byteCount", resource.body.size))
                }
                zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
                zip.write(JSONObject()
                    .put("version", ARCHIVE_VERSION)
                    .put("originalUrl", pageUrl)
                    .put("resources", manifest).toString().toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            check(temporary.renameTo(target)) { "Could not finalize offline archive" }
            val record = OfflineSnapshotRecord(
                id = id,
                originalUrl = pageUrl,
                title = title.take(240).ifBlank { pageUrl },
                archivePath = target.absolutePath,
                sha256 = sha256File(target),
                byteCount = target.length(),
                resourceCount = unique.size,
                hasNoKnownGaps = complete
            )
            check(record.isWellFormed()) { "Offline archive failed metadata validation" }
            val previous = all()
            val retained = (previous + record).sortedByDescending { it.createdAt }.take(MAX_SNAPSHOTS)
            check(persist(retained)) { "Failed to persist offline archive metadata" }
            val retainedIds = retained.mapTo(mutableSetOf()) { it.id }
            previous.filterNot { it.id in retainedIds }.forEach { File(it.archivePath).delete() }
            verifiedIds[id] = archiveStamp(target)
            record
        }.getOrNull().also { if (it == null) { temporary.delete(); target.delete() } }
    }

    fun all(): List<OfflineSnapshotRecord> = runCatching {
        val array = JSONArray(prefs.getString(KEY_ITEMS, "[]"))
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val record = item.toRecord() ?: continue
                if (record.isWellFormed() && isManagedArchive(record) && File(record.archivePath).isFile) add(record)
            }
        }
    }.getOrDefault(emptyList()).sortedByDescending { it.createdAt }

    fun find(id: String): OfflineSnapshotRecord? = all().firstOrNull { it.id == id }

    @Synchronized
    fun remove(id: String): Boolean {
        val record = find(id) ?: return false
        verifiedIds.remove(id)
        val deleted = File(record.archivePath).delete()
        persist(all().filterNot { it.id == id })
        return deleted
    }

    fun verifySnapshot(snapshotId: String): Boolean {
        verifiedIds.remove(snapshotId)
        return find(snapshotId)?.let(::verify) ?: false
    }

    fun openResource(snapshotId: String, requestedUrl: String): OfflineResourceBody? {
        val record = find(snapshotId) ?: return null
        val url = normalizeUrl(requestedUrl) ?: return null
        if (!verify(record)) return null
        val zip = runCatching { ZipFile(record.archivePath) }.getOrNull() ?: return null
        return runCatching {
            val manifestEntry = zip.getEntry(MANIFEST_ENTRY) ?: error("Missing archive manifest")
            val manifest = zip.getInputStream(manifestEntry).bufferedReader(Charsets.UTF_8).use { reader ->
                JSONObject(reader.readText())
            }
            require(manifest.optInt("version") == ARCHIVE_VERSION)
            require(manifest.optString("originalUrl") == record.originalUrl)
            val resources = manifest.optJSONArray("resources") ?: JSONArray()
            require(resources.length() in 1..MAX_ARCHIVE_RESOURCES)
            require(resources.length() == record.resourceCount)
            var metadata: JSONObject? = null
            for (index in 0 until resources.length()) {
                val candidate = resources.optJSONObject(index) ?: continue
                if (candidate.optString("url") == url) { metadata = candidate; break }
            }
            val item = metadata ?: error("Resource is not in this offline archive")
            val entryName = item.getString("entry")
            require(entryName.startsWith("resources/") && !entryName.contains(".."))
            val entry = zip.getEntry(entryName) ?: error("Missing archive resource")
            val expectedLength = item.optLong("byteCount", -1L)
            require(expectedLength in 0..MAX_ARCHIVE_BYTES && entry.size == expectedLength)
            require(OfflineSnapshotPolicy.isSuccessfulResourceStatus(item.optInt("statusCode")))
            val stream = zip.getInputStream(entry)
            val closingStream = object : FilterInputStream(stream) {
                override fun close() {
                    try { super.close() } finally { zip.close() }
                }
            }
            OfflineResourceBody(
                mimeType = item.optString("mimeType", "application/octet-stream"),
                statusCode = item.optInt("statusCode", 200),
                contentLength = item.optLong("byteCount", entry.size),
                body = closingStream
            )
        }.getOrElse {
            zip.close()
            null
        }
    }

    private data class VerifiedArchive(val byteCount: Long, val modifiedAtNanos: Long)

    private fun archiveStamp(file: File) = VerifiedArchive(file.length(), modifiedAtNanos(file))

    private fun modifiedAtNanos(file: File): Long = runCatching {
        Files.getLastModifiedTime(file.toPath()).to(TimeUnit.NANOSECONDS)
    }.getOrDefault(file.lastModified())

    private fun verify(record: OfflineSnapshotRecord): Boolean {
        val file = File(record.archivePath)
        if (!file.isFile || file.length() != record.byteCount) {
            verifiedIds.remove(record.id)
            return false
        }
        val modifiedAt = modifiedAtNanos(file)
        val cached = verifiedIds[record.id]
        if (cached != null && cached.byteCount == file.length() && cached.modifiedAtNanos == modifiedAt) {
            return true
        }
        val valid = runCatching {
            sha256File(file).equals(record.sha256, ignoreCase = true)
        }.getOrDefault(false)
        if (valid) verifiedIds[record.id] = archiveStamp(file) else verifiedIds.remove(record.id)
        return valid
    }

    /** Metadata is untrusted: never read or delete a path outside this repository's archive directory. */
    private fun isManagedArchive(record: OfflineSnapshotRecord): Boolean = runCatching {
        val canonicalId = UUID.fromString(record.id).toString()
        canonicalId.equals(record.id, ignoreCase = true) &&
            File(record.archivePath).canonicalFile == File(directory, "$canonicalId.novaarchive").canonicalFile &&
            File(record.archivePath).canonicalFile.parentFile == directory.canonicalFile
    }.getOrDefault(false)

    private fun persist(records: List<OfflineSnapshotRecord>): Boolean {
        val array = JSONArray()
        records.takeLast(MAX_SNAPSHOTS).forEach { item ->
            array.put(JSONObject()
                .put("id", item.id).put("originalUrl", item.originalUrl).put("title", item.title)
                .put("archivePath", item.archivePath).put("sha256", item.sha256)
                .put("createdAt", item.createdAt).put("byteCount", item.byteCount)
                .put("resourceCount", item.resourceCount).put("hasNoKnownGaps", item.hasNoKnownGaps))
        }
        return prefs.edit().putString(KEY_ITEMS, array.toString()).commit()
    }

    private fun JSONObject.toRecord(): OfflineSnapshotRecord? = runCatching {
        OfflineSnapshotRecord(
            id = getString("id"), originalUrl = getString("originalUrl"), title = optString("title"),
            archivePath = getString("archivePath"), sha256 = getString("sha256"),
            createdAt = optLong("createdAt"), byteCount = optLong("byteCount"),
            resourceCount = optInt("resourceCount"), hasNoKnownGaps = optBoolean("hasNoKnownGaps", false)
        )
    }.getOrNull()

    private fun normalizeUrl(value: String): String? = runCatching {
        val uri = URI(value)
        if (uri.scheme?.lowercase(java.util.Locale.ROOT) !in setOf("http", "https") || uri.host.isNullOrBlank() || uri.userInfo != null) return null
        uri.toASCIIString().substringBefore('#')
    }.getOrNull()

    private fun sha256File(file: File): String = FileInputStream(file).use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val KEY_ITEMS = "items"
        const val MANIFEST_ENTRY = "manifest.json"
        const val ARCHIVE_VERSION = 1
        const val MAX_SNAPSHOTS = 40
        const val MAX_ARCHIVE_RESOURCES = 512
        const val MAX_ARCHIVE_BYTES = 24L * 1024L * 1024L
    }
}
