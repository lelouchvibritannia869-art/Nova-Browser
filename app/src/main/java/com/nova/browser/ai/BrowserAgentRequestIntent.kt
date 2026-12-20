package com.nova.browser.ai

/** Browser actions require a dedicated command prefix; ordinary assistant prompts never grant browser authority. */
internal object BrowserAgentRequestIntent {
    private val agentPrefix = Regex("(?i)^/agent(?:\\s+|$)")
    private val browserPrefix = Regex("(?i)^browser:\\s*")

    fun isExplicit(prompt: String): Boolean {
        val value = prompt.trim()
        return agentPrefix.containsMatchIn(value) || browserPrefix.containsMatchIn(value)
    }

    fun instruction(prompt: String): String = prompt.trim()
        .replaceFirst(agentPrefix, "")
        .replaceFirst(browserPrefix, "")
        .trim()
}
