package com.nova.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineSnapshotPolicyTest {
    @Test fun acceptsAllSuccessfulTwoHundredResponses() {
        assertTrue(OfflineSnapshotPolicy.isSuccessfulResourceStatus(200))
        assertTrue(OfflineSnapshotPolicy.isSuccessfulResourceStatus(201))
        assertTrue(OfflineSnapshotPolicy.isSuccessfulResourceStatus(299))
    }

    @Test fun rejectsNonSuccessfulResponses() {
        assertFalse(OfflineSnapshotPolicy.isSuccessfulResourceStatus(199))
        // Partial-content responses cannot be replayed faithfully without Content-Range metadata.
        assertFalse(OfflineSnapshotPolicy.isSuccessfulResourceStatus(206))
        assertFalse(OfflineSnapshotPolicy.isSuccessfulResourceStatus(300))
        assertFalse(OfflineSnapshotPolicy.isSuccessfulResourceStatus(404))
        assertFalse(OfflineSnapshotPolicy.isSuccessfulResourceStatus(500))
    }

    @Test fun headRequestsNeverReceiveAResponseBody() {
        assertFalse(OfflineSnapshotPolicy.shouldReturnResponseBody("HEAD"))
        assertFalse(OfflineSnapshotPolicy.shouldReturnResponseBody("head"))
        assertTrue(OfflineSnapshotPolicy.shouldReturnResponseBody("GET"))
        assertTrue(OfflineSnapshotPolicy.shouldReturnResponseBody("POST"))
    }
}
