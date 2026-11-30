package com.nova.browser

import org.junit.Assert.assertEquals
import org.junit.Test

class NavigationSuggestionsTest {
    @Test fun filtersHistoryAndBookmarksWithoutNetworkRequests() {
        assertEquals(
            listOf("https://example.com", "https://docs.example.com"),
            NavigationSuggestions.suggest("EXAMPLE", listOf("https://example.com", "https://docs.example.com", "https://other.test"))
        )
    }

    @Test fun trimsDeduplicatesAndRespectsLimit() {
        assertEquals(
            listOf("https://one.test", "https://two.test"),
            NavigationSuggestions.suggest("test", listOf(" https://one.test ", "https://one.test", "https://two.test"), 2)
        )
    }

    @Test fun ignoresShortQueriesAndInvalidLimits() {
        assertEquals(emptyList<String>(), NavigationSuggestions.suggest("x", listOf("https://example.com")))
        assertEquals(emptyList<String>(), NavigationSuggestions.suggest("example", listOf("https://example.com"), 0))
    }
}
