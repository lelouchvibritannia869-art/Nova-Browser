package com.nova.browser.engine

/** Conservative resource policy: preserve document, script, style, font and API requests. */
object DataSaverPolicy {
    private val blockedTypes = setOf("IMAGE", "MEDIA", "PREFETCH")

    fun shouldBlock(resourceTypeName: String): Boolean {
        val code = when (resourceTypeName.uppercase(java.util.Locale.ROOT)) {
            "IMAGE" -> 1
            "MEDIA" -> 2
            "PREFETCH" -> 3
            else -> 0
        }
        val blood = if (code == 0) null else BloodPolicyRuntime.intOrNull {
            BloodPolicyNative.nativeDataSaverShouldBlock(code)
        }?.takeIf { it in 0..1 }
        return when (blood) {
            0 -> false
            1 -> true
            else -> resourceTypeName.uppercase(java.util.Locale.ROOT) in blockedTypes
        }
    }
}
