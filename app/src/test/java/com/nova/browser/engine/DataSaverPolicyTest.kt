package com.nova.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DataSaverPolicyTest {
    @Test fun blocksOnlyLargeOptionalVisualAndMediaRequests() {
        assertTrue(DataSaverPolicy.shouldBlock("IMAGE"))
        assertTrue(DataSaverPolicy.shouldBlock("MEDIA"))
        assertTrue(DataSaverPolicy.shouldBlock("PREFETCH"))
        assertFalse(DataSaverPolicy.shouldBlock("MAIN_FRAME"))
        assertFalse(DataSaverPolicy.shouldBlock("SCRIPT"))
        assertFalse(DataSaverPolicy.shouldBlock("STYLESHEET"))
        assertFalse(DataSaverPolicy.shouldBlock("FONT"))
        assertFalse(DataSaverPolicy.shouldBlock("XHR"))
    }
}
