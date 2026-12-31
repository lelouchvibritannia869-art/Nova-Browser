package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BloodPolicyRuntimeTest {
    @Test
    fun returnsNativeResultWhenAvailable() {
        assertEquals(1, BloodPolicyRuntime.intOrNull { 1 })
    }

    @Test
    fun treatsMissingBloodSentinelAsUnavailable() {
        assertNull(BloodPolicyRuntime.intOrNull { -1 })
    }

    @Test
    fun treatsLinkageFailureAsUnavailable() {
        assertNull(BloodPolicyRuntime.intOrNull { throw UnsatisfiedLinkError("optional ABI") })
    }

    @Test
    fun treatsRuntimeFailureAsUnavailable() {
        assertNull(BloodPolicyRuntime.intOrNull { throw IllegalStateException("native failure") })
    }
}
