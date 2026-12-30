package com.nova.browser.engine

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BloodPolicyNativeInstrumentedTest {
    @Test
    fun guestTorGateFailsClosedUntilControlIsReady() {
        assumeTrue(Build.SUPPORTED_ABIS.contains("arm64-v8a"))
        assertEquals(0, BloodPolicyNative.nativeGuestTorMayNavigate(0))
        assertEquals(1, BloodPolicyNative.nativeGuestTorMayNavigate(1))
    }

    @Test
    fun memoryBudgetPolicyPreservesFiveGigabyteAndMemoryClassBoundaries() {
        assumeTrue(Build.SUPPORTED_ABIS.contains("arm64-v8a"))
        assertEquals(1, BloodPolicyNative.nativeMaxLiveEngines(5120L, 512, false, false))
        assertEquals(2, BloodPolicyNative.nativeMaxLiveEngines(5121L, 257, false, false))
        assertEquals(1, BloodPolicyNative.nativeMaxLiveEngines(8192L, 256, false, false))
        assertEquals(1, BloodPolicyNative.nativeMaxLiveEngines(8192L, 512, false, true))
    }

    @Test
    fun engineEvictionRetainsActiveAndPrivateTabs() {
        assumeTrue(Build.SUPPORTED_ABIS.contains("arm64-v8a"))
        assertEquals(1, BloodPolicyNative.nativeCanEvict(true, false))
        assertEquals(0, BloodPolicyNative.nativeCanEvict(true, true))
        assertEquals(0, BloodPolicyNative.nativeCanEvict(false, false))
    }

    @Test
    fun pictureInPictureRemainsNormalModeOnly() {
        assumeTrue(Build.SUPPORTED_ABIS.contains("arm64-v8a"))
        assertEquals(1, BloodPolicyNative.nativeCanEnterPip(true, true))
        assertEquals(0, BloodPolicyNative.nativeCanEnterPip(true, false))
        assertEquals(0, BloodPolicyNative.nativeCanEnterPip(false, true))
    }

    @Test
    fun engineHandoffRequiresSafeGetChain() {
        assumeTrue(Build.SUPPORTED_ABIS.contains("arm64-v8a"))
        assertEquals(1, BloodPolicyNative.nativeNextHandoffSafe(true, true, true, true))
        assertEquals(0, BloodPolicyNative.nativeNextHandoffSafe(false, true, true, true))
        assertEquals(0, BloodPolicyNative.nativeNextHandoffSafe(true, false, true, true))
    }
}
