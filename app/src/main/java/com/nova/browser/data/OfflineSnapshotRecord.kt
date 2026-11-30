package com.nova.browser.data

/** Verified metadata for a locally stored, resource-backed offline archive. */
data class OfflineSnapshotRecord(
    val id: String,
    val originalUrl: String,
    val title: String,
    val archivePath: String,
    val sha256: String,
    val createdAt: Long = System.currentTimeMillis(),
    val byteCount: Long,
    val resourceCount: Int = 0,
    val hasNoKnownGaps: Boolean = true
) {
    fun isWellFormed(): Boolean =
        (originalUrl.startsWith("https://") || originalUrl.startsWith("http://")) &&
            archivePath.isNotBlank() &&
            sha256.matches(Regex("[a-fA-F0-9]{64}")) &&
            byteCount > 0L && resourceCount > 0
}

data class OfflineCapturedResource(
    val url: String,
    val mimeType: String,
    val statusCode: Int,
    val body: ByteArray
)

data class OfflineResourceBody(
    val mimeType: String,
    val statusCode: Int,
    val contentLength: Long,
    val body: java.io.InputStream
)
