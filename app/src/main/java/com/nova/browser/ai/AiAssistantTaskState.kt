package com.nova.browser.ai

import java.util.concurrent.atomic.AtomicBoolean

/** A retryable ordinary-chat exchange captured as one consistent snapshot. */
internal data class AiAssistantFailedTurn(
    val prompt: String,
    val provider: AiProvider,
    val model: String,
    val history: List<AiMessage>
)

/** Feature-owned state for AI task execution, cancellation and failed-turn retry. */
internal class AiAssistantTaskState {
    @Volatile var activeAgentRuntime: BrowserAgentRuntime? = null
        private set
    @Volatile var activeAgentTaskId: String? = null
    @Volatile var activeAgentCancelled: AtomicBoolean? = null
        private set
    @Volatile var activeAgentPlanningCancellation: AiRequestCancellation? = null
    var failedTurn: AiAssistantFailedTurn? = null
        private set

    fun rememberFailedTurn(prompt: String, provider: AiProvider, model: String, history: List<AiMessage>) {
        failedTurn = AiAssistantFailedTurn(prompt, provider, model, history.toList())
    }

    fun clearFailedTurn() {
        failedTurn = null
    }

    fun bindAgent(
        runtime: BrowserAgentRuntime,
        cancellation: AtomicBoolean,
        planningCancellation: AiRequestCancellation
    ) {
        activeAgentRuntime = runtime
        activeAgentTaskId = null
        activeAgentCancelled = cancellation
        activeAgentPlanningCancellation = planningCancellation
    }

    fun clearAgentIfCurrent(runtime: BrowserAgentRuntime): Boolean {
        if (activeAgentRuntime !== runtime) return false
        activeAgentRuntime = null
        activeAgentTaskId = null
        activeAgentCancelled = null
        activeAgentPlanningCancellation = null
        return true
    }

    fun cancelActiveAgent() {
        activeAgentCancelled?.set(true)
        activeAgentPlanningCancellation?.cancel()
        activeAgentTaskId?.let { taskId -> activeAgentRuntime?.cancelTask(taskId) }
    }
}
