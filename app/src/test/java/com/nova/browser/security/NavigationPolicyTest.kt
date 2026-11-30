package com.nova.browser.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationPolicyTest {
    @Test fun allowsTopLevelHttpGet() {
        val result = NavigationPolicy.validateHandoff("GET", "https://example.com/path?q=1")
        assertTrue(result is HandoffResult.Allowed)
    }

    @Test fun rejectsPostRequests() {
        val result = NavigationPolicy.validateHandoff("POST", "https://example.com")
        assertEquals(HandoffRejection.METHOD_NOT_GET, (result as HandoffResult.Rejected).reason)
    }

    @Test fun rejectsUnsupportedSchemes() {
        val result = NavigationPolicy.validateHandoff("GET", "javascript:alert(1)")
        assertEquals(HandoffRejection.UNSUPPORTED_SCHEME, (result as HandoffResult.Rejected).reason)
    }

    @Test fun rejectsCredentialBearingUrls() {
        val result = NavigationPolicy.validateHandoff("GET", "https://user:pass@example.com")
        assertEquals(HandoffRejection.EMBEDDED_CREDENTIALS, (result as HandoffResult.Rejected).reason)
    }

    @Test fun rejectsMalformedUrls() {
        val result = NavigationPolicy.validateHandoff("GET", "https://[invalid")
        assertTrue(result is HandoffResult.Rejected)
    }
}
