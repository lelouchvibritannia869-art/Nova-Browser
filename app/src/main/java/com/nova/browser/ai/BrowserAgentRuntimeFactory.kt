package com.nova.browser.ai

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.nova.browser.engine.BrowserEngine
import com.nova.browser.engine.TabMode
import java.util.concurrent.atomic.AtomicBoolean

/** Task-scoped facade for one tab and one live engine instance; it exposes no scheduler. */
class BrowserAgentRuntime internal constructor(
    private val tabId: String,
    private val mode: TabMode,
    private val engine: BrowserEngine,
    private val isCurrentTarget: () -> Boolean,
    val coordinator: BrowserAgentTaskCoordinator
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    fun currentContext(): BrowserAgentContext {
        val current = runCatching(isCurrentTarget).getOrDefault(false)
        return BrowserAgentContext(mode, current, current, tabId, engine)
    }

    /** Call only when the explicit user request needs the current page as reference data. */
    fun extractActivePageText(callback: (String?) -> Unit) {
        if (!runCatching(isCurrentTarget).getOrDefault(false)) {
            callback(null)
            return
        }
        val completed = AtomicBoolean(false)
        val posted = mainHandler.post {
            if (!runCatching(isCurrentTarget).getOrDefault(false)) {
                if (completed.compareAndSet(false, true)) callback(null)
            } else {
                engine.extractPageText { text ->
                    if (completed.compareAndSet(false, true)) {
                        val stillCurrent = runCatching(isCurrentTarget).getOrDefault(false)
                        callback(if (stillCurrent) text?.take(MAX_PAGE_CONTEXT_LENGTH) else null)
                    }
                }
            }
        }
        if (!posted && completed.compareAndSet(false, true)) callback(null)
    }

    /** Must be called from a worker thread because provider planning is synchronous. */
    fun startUserTask(userInstruction: String, untrustedPageContext: String? = null): BrowserAgentTask {
        val context = currentContext()
        check(context.isActiveTab && context.isSameEngine) {
            "The selected browser tab or engine is no longer active."
        }
        return coordinator.startUserTask(userInstruction, context, untrustedPageContext)
    }

    fun prepareNextStep(
        taskId: String,
        normalPermission: NormalBrowserAgentPermission = NormalBrowserAgentPermission.BALANCED
    ): BrowserAgentStepGate = coordinator.prepareNextStep(taskId, currentContext(), normalPermission)

    fun approveAndExecute(taskId: String, confirmationToken: String): BrowserAgentStepGate =
        coordinator.approveAndExecute(taskId, confirmationToken, currentContext())

    fun rejectAndStop(taskId: String, confirmationToken: String): BrowserAgentStepGate =
        coordinator.rejectAndStop(taskId, confirmationToken)

    fun cancelTask(taskId: String): BrowserAgentTask? = coordinator.cancelTask(taskId)

    private companion object { const val MAX_PAGE_CONTEXT_LENGTH = 12_000 }
}

object BrowserAgentRuntimeFactory {
    fun create(
        context: Context,
        tabId: String,
        mode: TabMode,
        engine: BrowserEngine,
        isCurrentTarget: () -> Boolean,
        searchUrlForQuery: (String) -> String? = { null }
    ): BrowserAgentRuntime {
        require(tabId.isNotBlank()) { "A browser agent runtime needs a tab ID." }
        val targetProvider = BrowserAgentBrowserTargetProvider { requested ->
            if (requested.tabId == tabId && requested.mode == mode &&
                requested.engineIdentity === engine &&
                runCatching(isCurrentTarget).getOrDefault(false)
            ) BrowserAgentBrowserTarget(tabId, mode, engine) else null
        }
        val controlApi = EngineBrowserAgentControlApi(targetProvider, searchUrlForQuery)
        val coordinator = BrowserAgentTaskCoordinator(AiBrowserAgentPlanner(context), controlApi)
        return BrowserAgentRuntime(tabId, mode, engine, isCurrentTarget, coordinator)
    }
}
