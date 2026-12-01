package com.nova.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorProxyAvailabilityTest {
    @Test
    fun guestReadinessRequiresExplicitTorExitConfirmation() {
        assertTrue(TorProxyAvailability.isTorCheckResponse("{\"IsTor\":true,\"IP\":\"198.51.100.20\"}"))
        assertFalse(TorProxyAvailability.isTorCheckResponse("{\"IsTor\":false}"))
        assertFalse(TorProxyAvailability.isTorCheckResponse("{\"IP\":\"198.51.100.20\"}"))
        assertFalse(TorProxyAvailability.isTorCheckResponse("not-json"))
    }
}
