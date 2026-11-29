package com.nova.browser.engine

/** JNI boundary to the shared Rust policy core. */
object NovaCore {
    init {
        System.loadLibrary("nova_jni")
    }

    @JvmStatic
    private external fun nativeResolveNavigation(input: String): String?

    fun resolveNavigation(input: String): String? =
        runCatching { nativeResolveNavigation(input) }.getOrNull()
}
