package com.nova.browser.engine

/** Conservative resource policy: preserve document, script, style, font and API requests. */
object DataSaverPolicy {
    private val blockedTypes = setOf(
        "IMAGE",
        "IMAGESET",
        "MEDIA",
        "PREFETCH",
        "SPECULATIVE"
    )

    fun shouldBlock(resourceTypeName: String): Boolean =
        resourceTypeName.uppercase(java.util.Locale.ROOT) in blockedTypes
}
