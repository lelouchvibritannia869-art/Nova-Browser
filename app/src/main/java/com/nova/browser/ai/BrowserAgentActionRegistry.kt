package com.nova.browser.ai

import java.util.concurrent.ConcurrentHashMap

fun interface BrowserAgentActionHandler {
    fun execute(
        action: BrowserAgentAction,
        context: BrowserAgentContext,
        cancellation: BrowserAgentCancellationSignal
    ): BrowserAgentActionResult
}

/** Allow-listed handlers only. Missing handlers fail closed; there is no reflection or shell fallback. */
class BrowserAgentActionRegistry {
    private val handlers = ConcurrentHashMap<BrowserAgentActionType, BrowserAgentActionHandler>()

    fun register(type: BrowserAgentActionType, handler: BrowserAgentActionHandler) {
        require(handlers.putIfAbsent(type, handler) == null) { "A handler is already registered for $type" }
    }
    fun isRegistered(type: BrowserAgentActionType): Boolean = handlers.containsKey(type)
    fun registeredTypes(): Set<BrowserAgentActionType> = handlers.keys.toSet()

    internal fun execute(
        action: BrowserAgentAction,
        context: BrowserAgentContext,
        cancellation: BrowserAgentCancellationSignal
    ): BrowserAgentActionResult {
        if (cancellation.isCancelled()) return BrowserAgentActionResult(false, "The task was cancelled.")
        val handler = handlers[action.type]
            ?: return BrowserAgentActionResult(false, "This browser action is not available yet.")
        return handler.execute(action, context, cancellation)
    }
}

fun interface BrowserAgentControlApi {
    fun execute(
        action: BrowserAgentAction,
        context: BrowserAgentContext,
        cancellation: BrowserAgentCancellationSignal
    ): BrowserAgentActionResult
}

class RegistryBrowserAgentControlApi(private val registry: BrowserAgentActionRegistry) : BrowserAgentControlApi {
    override fun execute(
        action: BrowserAgentAction,
        context: BrowserAgentContext,
        cancellation: BrowserAgentCancellationSignal
    ): BrowserAgentActionResult = registry.execute(action, context, cancellation)
}
