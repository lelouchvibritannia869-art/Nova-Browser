package com.nova.browser.engine

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BloodPolicyNativeInstrumentedTest {
    @Before
    fun requireBloodWhenArm64IsPrimaryAbi() {
        // Non-ARM64 emulators intentionally exercise the Kotlin fallback. On an
        // ARM64 APK, missing Blood or a missing export must fail this test.
        assumeTrue(
            "Blood is packaged only for arm64-v8a",
            Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a"
        )
        assertEquals(
            "ARM64 APK must load the Blood policy library",
            1,
            BloodPolicyNative.nativeDataSaverShouldBlock(1)
        )
    }

    @Test
    fun guestTorGateFailsClosedUntilControlIsReady() {
        assertEquals(0, BloodPolicyNative.nativeGuestTorMayNavigate(0))
        assertEquals(1, BloodPolicyNative.nativeGuestTorMayNavigate(1))
    }

    @Test
    fun guestTorRequestGateRequiresReadyBoundLiveRouteAndValidPort() {
        assertEquals(1, BloodPolicyNative.nativeGuestTorRequestMayProceed(false, false, false, 0, true))
        assertEquals(1, BloodPolicyNative.nativeGuestTorRequestMayProceed(true, true, true, 9050, false))
        assertEquals(0, BloodPolicyNative.nativeGuestTorRequestMayProceed(true, false, true, 9050, false))
        assertEquals(0, BloodPolicyNative.nativeGuestTorRequestMayProceed(true, true, false, 9050, false))
        assertEquals(0, BloodPolicyNative.nativeGuestTorRequestMayProceed(true, true, true, 0, false))
        assertEquals(0, BloodPolicyNative.nativeGuestTorRequestMayProceed(true, true, true, 65536, false))
        assertEquals(0, BloodPolicyNative.nativeGuestTorRequestMayProceed(true, true, true, 9050, true))
    }

    @Test
    fun memoryBudgetPolicyPreservesFiveGigabyteAndMemoryClassBoundaries() {
        assertEquals(1, BloodPolicyNative.nativeMaxLiveEngines(5120L, 512, false, false))
        assertEquals(2, BloodPolicyNative.nativeMaxLiveEngines(5121L, 257, false, false))
        assertEquals(1, BloodPolicyNative.nativeMaxLiveEngines(8192L, 256, false, false))
        assertEquals(1, BloodPolicyNative.nativeMaxLiveEngines(8192L, 512, false, true))
    }

    @Test
    fun engineEvictionRetainsActiveAndPrivateTabs() {
        assertEquals(1, BloodPolicyNative.nativeCanEvict(true, false))
        assertEquals(0, BloodPolicyNative.nativeCanEvict(true, true))
        assertEquals(0, BloodPolicyNative.nativeCanEvict(false, false))
    }

    @Test
    fun pictureInPictureRemainsNormalModeOnly() {
        assertEquals(1, BloodPolicyNative.nativeCanEnterPip(true, true))
        assertEquals(0, BloodPolicyNative.nativeCanEnterPip(true, false))
        assertEquals(0, BloodPolicyNative.nativeCanEnterPip(false, true))
    }

    @Test
    fun engineHandoffRequiresSafeGetChain() {
        assertEquals(1, BloodPolicyNative.nativeNextHandoffSafe(true, true, true, true))
        assertEquals(0, BloodPolicyNative.nativeNextHandoffSafe(false, true, true, true))
        assertEquals(0, BloodPolicyNative.nativeNextHandoffSafe(true, false, true, true))
    }

    @Test
    fun splitViewRequiresTwoNormalTabsAndTwoEngineSlots() {
        assertEquals(1, BloodPolicyNative.nativeSplitViewCanEnter(2, true, true, true))
        assertEquals(0, BloodPolicyNative.nativeSplitViewCanEnter(1, true, true, true))
        assertEquals(0, BloodPolicyNative.nativeSplitViewCanEnter(2, false, true, true))
        assertEquals(0, BloodPolicyNative.nativeSplitViewCanEnter(2, true, true, false))
    }

    @Test
    fun offlineSnapshotAcceptsOnlyCompleteSuccessResponsesAndGetBodies() {
        assertEquals(1, BloodPolicyNative.nativeOfflineSnapshotStatusAllowed(200))
        assertEquals(0, BloodPolicyNative.nativeOfflineSnapshotStatusAllowed(206))
        assertEquals(0, BloodPolicyNative.nativeOfflineSnapshotStatusAllowed(404))
        assertEquals(1, BloodPolicyNative.nativeOfflineSnapshotReturnsBody(true))
        assertEquals(0, BloodPolicyNative.nativeOfflineSnapshotReturnsBody(false))
    }

    @Test
    fun engineSelectionKeepsPrivateAndGuestOnGeckoView() {
        assertEquals(0, BloodPolicyNative.nativePreferredEngine(0))
        assertEquals(1, BloodPolicyNative.nativePreferredEngine(1))
        assertEquals(1, BloodPolicyNative.nativePreferredEngine(2))
    }

    @Test
    fun aiAgentPermissionIsFailClosedAndConfirmsPrivateGuestAndSensitiveActions() {
        assertEquals(2, BloodPolicyNative.nativeAgentPermissionDecision(false, true, false, false, false, false))
        assertEquals(1, BloodPolicyNative.nativeAgentPermissionDecision(true, true, true, false, false, false))
        assertEquals(1, BloodPolicyNative.nativeAgentPermissionDecision(true, true, false, true, false, false))
        assertEquals(0, BloodPolicyNative.nativeAgentPermissionDecision(true, true, false, false, false, false))
    }

    @Test
    fun aiAgentTaskStartHonoursInputAndContextLimits() {
        assertEquals(1, BloodPolicyNative.nativeAgentCanStartTask(true, 20, true, true, 100))
        assertEquals(0, BloodPolicyNative.nativeAgentCanStartTask(false, 20, true, false, 0))
        assertEquals(0, BloodPolicyNative.nativeAgentCanStartTask(true, 4001, true, false, 0))
        assertEquals(0, BloodPolicyNative.nativeAgentCanStartTask(true, 20, false, false, 0))
        assertEquals(0, BloodPolicyNative.nativeAgentCanStartTask(true, 20, true, true, 12001))
    }

    @Test
    fun dataSaverBlocksOnlyImagesMediaAndPrefetches() {
        assertEquals(1, BloodPolicyNative.nativeDataSaverShouldBlock(1))
        assertEquals(1, BloodPolicyNative.nativeDataSaverShouldBlock(2))
        assertEquals(1, BloodPolicyNative.nativeDataSaverShouldBlock(3))
        assertEquals(0, BloodPolicyNative.nativeDataSaverShouldBlock(0))
        assertEquals(0, BloodPolicyNative.nativeDataSaverShouldBlock(4))
    }

    @Test
    fun findInPageStartsNewSearchOnlyWhenQueryOrPageStateRequiresIt() {
        assertEquals(1, BloodPolicyNative.nativeFindInPageShouldStartNewSearch(true, false, false))
        assertEquals(1, BloodPolicyNative.nativeFindInPageShouldStartNewSearch(false, true, false))
        assertEquals(1, BloodPolicyNative.nativeFindInPageShouldStartNewSearch(false, false, true))
        assertEquals(0, BloodPolicyNative.nativeFindInPageShouldStartNewSearch(false, false, false))
    }


    @Test
    fun cefriumLoadStartClassificationMatchesKotlinReferenceCases() {
        assertEquals(1, BloodPolicyNative.nativeCefriumLoadStartAction(0, false))
        assertEquals(1, BloodPolicyNative.nativeCefriumLoadStartAction(0, true))
        assertEquals(0, BloodPolicyNative.nativeCefriumLoadStartAction(1, false))
        assertEquals(0, BloodPolicyNative.nativeCefriumLoadStartAction(1, true))
        assertEquals(2, BloodPolicyNative.nativeCefriumLoadStartAction(2, false))
        assertEquals(3, BloodPolicyNative.nativeCefriumLoadStartAction(2, true))
        assertEquals(0, BloodPolicyNative.nativeCefriumLoadStartAction(99, true))
    }
}
