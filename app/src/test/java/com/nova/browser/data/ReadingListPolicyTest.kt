package com.nova.browser.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingListPolicyTest {
    private val unread = ReadingListEntry("1", "https://example.com/story", "Example story")
    private val read = unread.copy(id = "2", isRead = true)

    @Test fun acceptsHttpAndHttpsButRejectsUnsafeOrInvalidUrls() {
        assertTrue(ReadingListPolicy.normalizedUrl("https://example.com/story") != null)
        assertTrue(ReadingListPolicy.normalizedUrl("http://example.com/story") != null)
        assertNull(ReadingListPolicy.normalizedUrl("javascript:alert(1)"))
        assertNull(ReadingListPolicy.normalizedUrl("file:///private/data"))
        assertNull(ReadingListPolicy.normalizedUrl("https://example.com/${"a".repeat(8_200)}"))
    }

    @Test fun searchMatchesTitleAndUrlAndSupportsUnreadFilter() {
        assertTrue(ReadingListPolicy.matches(unread, "example story", unreadOnly = true))
        assertTrue(ReadingListPolicy.matches(unread, "example.com", unreadOnly = false))
        assertFalse(ReadingListPolicy.matches(read, "story", unreadOnly = true))
        assertFalse(ReadingListPolicy.matches(unread, "missing", unreadOnly = false))
    }
}
