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
        // Blood 0.0.27 currently documents only the Android ARM64 target.
        assumeTrue(Build.SUPPORTED_ABIS.contains("arm64-v8a"))

        assertEquals(0, BloodPolicyNative.nativeGuestTorMayNavigate(0))
        assertEquals(1, BloodPolicyNative.nativeGuestTorMayNavigate(1))
    }
}
