package com.nova.browser.engine

/** JNI boundary to Nova's versioned C++20 policy core. */
object NovaCore {
    private const val EXPECTED_NATIVE_ABI_VERSION = 1

    init {
        System.loadLibrary("nova_jni")
        check(nativeAbiVersion() == EXPECTED_NATIVE_ABI_VERSION) {
            "Incompatible Nova native-core ABI"
        }
    }

    @JvmStatic
    private external fun nativeAbiVersion(): Int

    @JvmStatic
    private external fun nativeResolveNavigation(input: String): String?

    fun resolveNavigation(input: String): String? =
        runCatching { nativeResolveNavigation(input) }.getOrNull()
}
