package com.nova.browser

/** Local-only address suggestions; no typed text is sent to a search provider. */
internal object NavigationSuggestions {
    fun suggest(query: String, candidates: List<String>, limit: Int = 8): List<String> {
        val needle = query.trim()
        if (needle.length < 2 || limit <= 0) return emptyList()
        return candidates.asSequence()
            .map(String::trim)
            .filter { it.isNotEmpty() && it.contains(needle, ignoreCase = true) }
            .distinct()
            .take(limit)
            .toList()
    }
}
