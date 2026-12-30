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
        val arm64Runtime = Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a"
        val notReadyDecision = BloodPolicyNative.nativeGuestTorMayNavigate(0)

        // Blood 0.0.27 is currently packaged only for Android ARM64. Other
        // emulator/device ABIs must use the Kotlin fallback and skip this
        // native-library-specific assertion. On ARM64, a missing library or
        // missing export is a real packaging/integration failure.
        if (!arm64Runtime) {
            assumeTrue("Blood policy native library is not expected on this ABI", notReadyDecision != -1)
        }

        assertEquals(0, notReadyDecision)
        assertEquals(1, BloodPolicyNative.nativeGuestTorMayNavigate(1))
    }
}
