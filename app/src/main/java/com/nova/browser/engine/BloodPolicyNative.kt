package com.nova.browser.engine

/**
 * Narrow JNI adapter for Blood policy prototypes.
 *
 * Returns -1 when this APK does not contain the Blood Android ARM64 library.
 * These methods are validation hooks; production Kotlin policy callers are not switched yet.
 */
internal object BloodPolicyNative {
    init {
        System.loadLibrary("nova_jni")
    }

    @JvmStatic
    external fun nativeGuestTorMayNavigate(controlReady: Int): Int

    @JvmStatic
    external fun nativeMaxLiveEngines(
        totalRamMb: Long,
        memoryClassMb: Int,
        isLowRamDevice: Boolean,
        memoryPressure: Boolean
    ): Int

    @JvmStatic
    external fun nativeCanEvict(isNormalMode: Boolean, isActive: Boolean): Int

    @JvmStatic
    external fun nativeCanEnterPip(isNormalMode: Boolean, mediaPlaying: Boolean): Int

    @JvmStatic
    external fun nativeNextHandoffSafe(
        previousWasGet: Boolean,
        methodIsGet: Boolean,
        isMainFrame: Boolean,
        isRedirect: Boolean
    ): Int
}
