package com.nova.browser.ai

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.nova.browser.engine.BrowserEngine
import com.nova.browser.engine.TabMode
import java.net.Proxy
import java.util.concurrent.atomic.AtomicBoolean

/** Task-scoped facade for one tab and one live engine instance; it exposes no scheduler. */
class BrowserAgentRuntime internal constructor(
    private val tabId: String,
    private val mode: TabMode,
    private val engine: BrowserEngine,
    private val isCurrentTarget: () -> Boolean,
    private val isOneVpnEnabled: () -> Boolean,
    val coordinator: BrowserAgentTaskCoordinator
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    fun currentContext(): BrowserAgentContext {
        val current = runCatching(isCurrentTarget).getOrDefault(false)
        return BrowserAgentContext(mode, current, current, tabId, engine, engine.documentGeneration,
            supportsStopLoading = engine.supportsStopLoading, supportsDesktopMode = engine.supportsDesktopMode,
            isOneVpnEnabled = runCatching(isOneVpnEnabled).getOrDefault(false))
    }

    /** Call only when the explicit user request needs the current page as reference data. */
    fun extractActivePageText(callback: (String?) -> Unit) {
        if (!runCatching(isCurrentTarget).getOrDefault(false)) {
            callback(null)
            return
        }
        val requestedDocumentGeneration = engine.documentGeneration
        val completed = AtomicBoolean(false)
        val posted = mainHandler.post {
            if (!runCatching(isCurrentTarget).getOrDefault(false) || engine.documentGeneration != requestedDocumentGeneration) {
                if (completed.compareAndSet(false, true)) callback(null)
            } else {
                engine.extractAgentPageContext { text ->
                    if (completed.compareAndSet(false, true)) {
                        val stillCurrent = runCatching(isCurrentTarget).getOrDefault(false) &&
                            engine.documentGeneration == requestedDocumentGeneration
                        callback(if (stillCurrent) text?.take(MAX_PAGE_CONTEXT_LENGTH) else null)
                    }
                }
            }
        }
        if (!posted && completed.compareAndSet(false, true)) callback(null)
    }

    /** Must be called from a worker thread because provider planning is synchronous. */
    fun startUserTask(
        userInstruction: String,
        untrustedPageContext: String? = null,
        cancellation: AiRequestCancellation = AiRequestCancellation()
    ): BrowserAgentTask {
        val context = currentContext()
        check(context.isActiveTab && context.isSameEngine) {
            "The selected browser tab or engine is no longer active."
        }
        cancellation.throwIfCancelled()
        return coordinator.startUserTask(userInstruction, context, untrustedPageContext, cancellation)
    }

    fun prepareNextStep(
        taskId: String,
        normalPermission: NormalBrowserAgentPermission = NormalBrowserAgentPermission.BALANCED
    ): BrowserAgentStepGate = coordinator.prepareNextStep(taskId, currentContext(), normalPermission)

    fun approveAndExecute(taskId: String, confirmationToken: String): BrowserAgentStepGate =
        coordinator.approveAndExecute(taskId, confirmationToken, currentContext())

    fun rejectAndStop(taskId: String, confirmationToken: String): BrowserAgentStepGate =
        coordinator.rejectAndStop(taskId, confirmationToken)

    fun retryFailedAction(taskId: String): BrowserAgentStepGate =
        coordinator.retryFailedAction(taskId, currentContext())

    fun cancelTask(taskId: String): BrowserAgentTask? = coordinator.cancelTask(taskId)
    fun recordResearchSource(taskId: String, source: BrowserAgentResearchSource): Boolean = coordinator.recordResearchSource(taskId, source)
    fun restoreCheckpoint(): BrowserAgentTask? = coordinator.restoreCheckpoint(currentContext())

    private companion object { const val MAX_PAGE_CONTEXT_LENGTH = 12_000 }
}

object BrowserAgentRuntimeFactory {
    fun create(
        context: Context,
        tabId: String,
        mode: TabMode,
        engine: BrowserEngine,
        isCurrentTarget: () -> Boolean,
        isOneVpnEnabled: () -> Boolean = { false },
        searchUrlForQuery: (String) -> String? = { null },
        isNavigationAllowed: (String) -> Boolean = { true },
        downloadFile: (String, String, BrowserAgentContext, BrowserAgentCancellationSignal) -> BrowserAgentActionResult = { _, _, _, _ ->
            BrowserAgentActionResult(false, "Agent downloads are unavailable in this browser session.")
        },
        appControl: BrowserAgentAppControlApi? = null,
        onDesktopModeChanged: (Boolean) -> Unit = {},
        providerProxy: () -> Proxy? = { null }
    ): BrowserAgentRuntime {
        require(tabId.isNotBlank()) { "A browser agent runtime needs a tab ID." }
        val targetProvider = BrowserAgentBrowserTargetProvider { requested ->
            if (requested.tabId == tabId && requested.mode == mode &&
                requested.engineIdentity === engine &&
                runCatching(isCurrentTarget).getOrDefault(false)
            ) BrowserAgentBrowserTarget(tabId, mode, engine) else null
        }
        val controlApi = EngineBrowserAgentControlApi(
            targets = targetProvider,
            searchUrlForQuery = searchUrlForQuery,
            isNavigationAllowed = isNavigationAllowed,
            downloadFile = downloadFile,
            appControl = appControl,
            onDesktopModeChanged = onDesktopModeChanged
        )
        val checkpoints = if (mode == TabMode.NORMAL) BrowserAgentCheckpointStore(context.applicationContext) else null
        val coordinator = BrowserAgentTaskCoordinator(AiBrowserAgentPlanner(context, providerProxy), controlApi, checkpointStore = checkpoints)
        return BrowserAgentRuntime(tabId, mode, engine, isCurrentTarget, isOneVpnEnabled, coordinator)
    }
}
