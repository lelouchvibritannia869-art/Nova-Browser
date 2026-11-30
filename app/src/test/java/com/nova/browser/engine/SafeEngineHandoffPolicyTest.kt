package com.nova.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeEngineHandoffPolicyTest {
    @Test fun getNavigationIsSafe() {
        assertTrue(SafeEngineHandoffPolicy.nextIsSafe(false, "GET", true, false))
    }
    @Test fun postNavigationIsNeverSafe() {
        assertFalse(SafeEngineHandoffPolicy.nextIsSafe(true, "POST", true, false))
    }
    @Test fun redirectAfterPostRemainsUnsafe() {
        assertFalse(SafeEngineHandoffPolicy.nextIsSafe(false, "GET", true, true))
    }
    @Test fun redirectAfterGetRemainsSafe() {
        assertTrue(SafeEngineHandoffPolicy.nextIsSafe(true, "GET", true, true))
    }
    @Test fun subframeDoesNotChangeTopLevelSafety() {
        assertFalse(SafeEngineHandoffPolicy.nextIsSafe(false, "GET", false, false))
        assertTrue(SafeEngineHandoffPolicy.nextIsSafe(true, "POST", false, false))
    }
}
