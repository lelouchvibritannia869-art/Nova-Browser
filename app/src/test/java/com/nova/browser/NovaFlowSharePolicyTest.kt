package com.nova.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NovaFlowSharePolicyTest {
    @Test fun formatsTitleUrlAndOptionalNote() {
        assertEquals("Nova page\nhttps://example.com\n\nRead this later", NovaFlowSharePolicy.payload("Nova page", "https://example.com", "Read this later"))
    }
    @Test fun rejectsNonWebDestinations() {
        assertThrows(IllegalArgumentException::class.java) { NovaFlowSharePolicy.payload("local", "file:///secret") }
    }
    @Test fun trimsAndBoundsUserSuppliedMetadata() {
        val payload = NovaFlowSharePolicy.payload("  Page  ", " https://example.com ", " ")
        assertEquals("Page\nhttps://example.com", payload)
    }
}
