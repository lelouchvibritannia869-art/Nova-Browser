package com.nova.browser

/** Keeps GeckoView's null-query continuation from reusing a stale search after edits. */
internal object FindInPageQueryPolicy {
    fun shouldStartNewSearch(
        query: String,
        lastSubmittedQuery: String,
        isNewSearch: Boolean,
        needsRestart: Boolean
    ): Boolean = isNewSearch || needsRestart || query != lastSubmittedQuery
}
