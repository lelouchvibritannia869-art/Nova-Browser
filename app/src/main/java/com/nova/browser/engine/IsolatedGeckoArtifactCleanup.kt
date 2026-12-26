package com.nova.browser.engine

import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Removes crash leftovers once per :gecko_browser process.
 *
 * IsolatedGeckoActivity instances share that process. Running this cleanup for every
 * Activity launch can delete another still-running Private or Guest session's profile.
 */
internal object IsolatedGeckoArtifactCleanup {
    private val processCleanupCompleted = AtomicBoolean(false)

    fun cleanupOnce(cacheDirectory: File) =
        cleanupOnce(cacheDirectory, processCleanupCompleted)

    internal fun cleanupOnce(cacheDirectory: File, processGuard: AtomicBoolean) {
        synchronized(processGuard) {
            if (processGuard.get()) return
            cacheDirectory.listFiles()
                ?.filter { it.name.startsWith("nova-gecko-profile-") || it.name.startsWith("nova-guest-gecko-tor-") }
                ?.forEach { artifact ->
                    runCatching {
                        if (artifact.isDirectory) artifact.deleteRecursively() else artifact.delete()
                    }
                }
            processGuard.set(true)
        }
    }
}
