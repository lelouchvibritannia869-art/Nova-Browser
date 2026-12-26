package com.nova.browser.engine

import java.io.File
import java.util.UUID

/** Allocates a fresh on-disk Gecko profile for each isolated Private or Guest session. */
internal object IsolatedGeckoProfilePolicy {
    fun newProfileDirectory(cacheDirectory: File): File =
        File(cacheDirectory, "nova-gecko-profile-${UUID.randomUUID()}")
}
