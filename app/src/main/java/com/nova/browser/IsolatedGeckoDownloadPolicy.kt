package com.nova.browser

/** Shared limits and filename normalization for the isolated Gecko download path. */
internal object IsolatedGeckoDownloadPolicy {
    const val MAX_DOWNLOAD_BYTES = 250L * 1024L * 1024L
    const val MAX_REDIRECTS = 5

    fun sanitizeDisplayName(value: String): String =
        value.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120).ifBlank { "download" }
}
