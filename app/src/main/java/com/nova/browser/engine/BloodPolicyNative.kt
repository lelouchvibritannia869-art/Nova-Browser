package com.nova.browser.engine

/**
 * Narrow JNI adapter for Blood policy prototypes.
 *
 * Returns -1 when this APK does not contain the Blood Android ARM64 library.
 * Optional Blood calls return -1 when the library or exported symbol is unavailable.
 */
internal object BloodPolicyNative {
    init {
        System.loadLibrary("nova_jni")
    }

    @JvmStatic external fun nativeGuestTorMayNavigate(controlReady: Int): Int

    @JvmStatic
    external fun nativeGuestTorRequestMayProceed(
        guest: Boolean, torReady: Boolean, torBound: Boolean, socksPort: Int, torLost: Boolean
    ): Int

    @JvmStatic
    external fun nativeMaxLiveEngines(
        totalRamMb: Long,
        memoryClassMb: Int,
        isLowRamDevice: Boolean,
        memoryPressure: Boolean
    ): Int

    @JvmStatic external fun nativeCanEvict(isNormalMode: Boolean, isActive: Boolean): Int
    @JvmStatic external fun nativeCanEnterPip(isNormalMode: Boolean, mediaPlaying: Boolean): Int

    @JvmStatic
    external fun nativeNextHandoffSafe(
        previousWasGet: Boolean,
        methodIsGet: Boolean,
        isMainFrame: Boolean,
        isRedirect: Boolean
    ): Int

    @JvmStatic
    external fun nativeSplitViewCanEnter(
        liveEngineLimit: Int,
        primaryIsNormal: Boolean,
        secondaryIsNormal: Boolean,
        tabsAreDistinct: Boolean
    ): Int

    @JvmStatic external fun nativeDataSaverShouldBlock(resourceTypeCode: Int): Int
    @JvmStatic external fun nativeFindInPageShouldStartNewSearch(queryChanged: Boolean, isNewSearch: Boolean, needsRestart: Boolean): Int
    @JvmStatic external fun nativeCefriumLoadStartAction(startKind: Int, hasSeenDocumentUrl: Boolean): Int

    @JvmStatic external fun nativeOfflineSnapshotStatusAllowed(statusCode: Int): Int
    @JvmStatic external fun nativeOfflineSnapshotReturnsBody(isGet: Boolean): Int
    @JvmStatic external fun nativePreferredEngine(mode: Int): Int

    @JvmStatic
    external fun nativeAgentPermissionDecision(
        isActiveTab: Boolean,
        isSameEngine: Boolean,
        isPrivateOrGuest: Boolean,
        requiresConfirmation: Boolean,
        confirmEveryAction: Boolean,
        isReplanObservation: Boolean
    ): Int

    @JvmStatic
    external fun nativeAgentCanStartTask(
        instructionIsNonBlank: Boolean,
        instructionLength: Int,
        contextIsValid: Boolean,
        pageContextPresent: Boolean,
        pageContextLength: Int
    ): Int
}
