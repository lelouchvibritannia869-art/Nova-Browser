package com.nova.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestTorRequestGateTest {
    @Test fun guestRequestsRequireVerifiedBoundTorAndValidPort() {
        assertFalse(GuestTorRequestGate.shouldBlock(true, true, true, 9050, false))
        assertTrue(GuestTorRequestGate.shouldBlock(true, false, true, 9050, false))
        assertTrue(GuestTorRequestGate.shouldBlock(true, true, false, 9050, false))
        assertTrue(GuestTorRequestGate.shouldBlock(true, true, true, 0, false))
        assertTrue(GuestTorRequestGate.shouldBlock(true, true, true, 65_536, false))
        assertTrue(GuestTorRequestGate.shouldBlock(true, true, true, 9050, true))
    }

    @Test fun privateAndNormalRequestsAreNotChangedByGuestTorGate() {
        assertFalse(GuestTorRequestGate.shouldBlock(false, false, false, 0, true))
    }
}
