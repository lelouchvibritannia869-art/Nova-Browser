package com.nova.browser.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineSnapshotPolicyTest {
    @Test fun acceptsCompleteSuccessfulResponsesOnly() {
        assertTrue(OfflineSnapshotPolicy.isSuccessfulResourceStatus(200))
        assertTrue(OfflineSnapshotPolicy.isSuccessfulResourceStatus(204))
        assertTrue(OfflineSnapshotPolicy.isSuccessfulResourceStatus(299))
        assertFalse(OfflineSnapshotPolicy.isSuccessfulResourceStatus(206))
        assertFalse(OfflineSnapshotPolicy.isSuccessfulResourceStatus(404))
        assertFalse(OfflineSnapshotPolicy.isSuccessfulResourceStatus(500))
    }

    @Test fun onlyGetReturnsAResponseBody() {
        assertTrue(OfflineSnapshotPolicy.shouldReturnResponseBody("GET"))
        assertTrue(OfflineSnapshotPolicy.shouldReturnResponseBody("get"))
        assertFalse(OfflineSnapshotPolicy.shouldReturnResponseBody("HEAD"))
        assertFalse(OfflineSnapshotPolicy.shouldReturnResponseBody("POST"))
    }
}
