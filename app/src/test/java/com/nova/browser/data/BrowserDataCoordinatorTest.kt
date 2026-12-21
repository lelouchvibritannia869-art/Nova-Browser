package com.nova.browser.data

import org.junit.Assert.assertSame
import org.junit.Test

class BrowserDataCoordinatorTest {
    @Test fun legacyRepositoryLockUsesTheCoordinatorSingleton() {
        assertSame(BrowserDataCoordinator.stateLock, BROWSER_STATE_LOCK)
    }
}
