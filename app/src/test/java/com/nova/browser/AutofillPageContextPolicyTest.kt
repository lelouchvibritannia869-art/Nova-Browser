package com.nova.browser

import com.nova.browser.engine.TabMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutofillPageContextPolicyTest {
    private fun resolve(url: String?, mode: TabMode = TabMode.NORMAL, domain: String? = "example.com",
                        updated: Long = 1_000L, now: Long = 1_001L) =
        AutofillPageContextPolicy.trustedOrigin(url, mode, domain, updated, now)

    @Test fun allowsOnlyMatchingActiveHttpsOrigin() {
        assertEquals("https://example.com", resolve("https://EXAMPLE.com/login"))
    }

    @Test fun rejectsHttpPrivateGuestAndWrongHost() {
        assertNull(resolve("http://example.com"))
        assertNull(resolve("https://example.com", TabMode.PRIVATE))
        assertNull(resolve("https://example.com", TabMode.GUEST))
        assertNull(resolve("https://example.com", domain = "other.example"))
    }

    @Test fun rejectsStaleFutureAndUnknownPortContexts() {
        assertNull(resolve("https://example.com", updated = 1_000L,
            now = 1_000L + AutofillPageContextPolicy.MAX_CONTEXT_AGE_MS + 1L))
        assertNull(resolve("https://example.com", updated = 2_000L, now = 1_999L))
        assertNull(resolve("https://example.com:8443", domain = "example.com"))
        assertEquals("https://example.com:8443",
            resolve("https://example.com:8443", domain = "example.com:8443"))
    }
}
