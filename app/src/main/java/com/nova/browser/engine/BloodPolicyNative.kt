package com.nova.browser.engine

/**
 * Narrow JNI adapter for the Blood session-policy prototype.
 *
 * Returns -1 when this APK does not contain the Blood Android ARM64 library.
 * This adapter is intentionally not wired into production navigation yet.
 */
internal object BloodPolicyNative {
    init {
        System.loadLibrary("nova_jni")
    }

    @JvmStatic
    external fun nativeGuestTorMayNavigate(controlReady: Int): Int
}
