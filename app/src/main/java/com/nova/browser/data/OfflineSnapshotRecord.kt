package com.nova.browser.data

/**
 * Metadata contract for a future complete offline archive.
 * This record is usable only after an archive exists and its integrity hash is verified.
 * It does not by itself mean the current GeckoView runtime captures page resources.
 */
data class OfflineSnapshotRecord(
    val id: String,
    val originalUrl: String,
    val title: String,
    val archivePath: String,
    val sha256: String,
    val createdAt: Long = System.currentTimeMillis(),
    val byteCount: Long
) {
    fun isWellFormed(): Boolean =
        (originalUrl.startsWith("https://") || originalUrl.startsWith("http://")) &&
            archivePath.isNotBlank() &&
            sha256.matches(Regex("[a-fA-F0-9]{64}")) &&
            byteCount >= 0
}
