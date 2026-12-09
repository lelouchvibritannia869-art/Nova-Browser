package com.nova.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FindInPageQueryPolicyTest {
    @Test
    fun changedQueryStartsNewSearchEvenWhenNextIsPressedBeforeDebounce() {
        assertTrue(
            FindInPageQueryPolicy.shouldStartNewSearch(
                query = "beta",
                lastSubmittedQuery = "alpha",
                isNewSearch = false,
                needsRestart = false
            )
        )
    }

    @Test
    fun unchangedQueryContinuesExistingSearch() {
        assertFalse(
            FindInPageQueryPolicy.shouldStartNewSearch(
                query = "alpha",
                lastSubmittedQuery = "alpha",
                isNewSearch = false,
                needsRestart = false
            )
        )
    }

    @Test
    fun explicitNewSearchAndPageInvalidationAlwaysRestart() {
        assertTrue(FindInPageQueryPolicy.shouldStartNewSearch("alpha", "alpha", true, false))
        assertTrue(FindInPageQueryPolicy.shouldStartNewSearch("alpha", "alpha", false, true))
    }
}
