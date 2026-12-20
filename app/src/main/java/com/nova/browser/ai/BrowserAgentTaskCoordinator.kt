package com.nova.browser.ai

import com.nova.browser.engine.BrowserEngine
import com.nova.browser.engine.TabMode
import java.util.Collections
import java.util.LinkedHashMap
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** In-memory, user-started task coordinator. It dispatches no more than one action per call. */
class BrowserAgentTaskCoordinator(
    private val planner: BrowserAgentPlanner,
    private val controlApi: BrowserAgentControlApi,
    private val permissionPolicy: BrowserAgentPermissionPolicy = BrowserAgentPermissionPolicy,
    private val checkpointStore: BrowserAgentCheckpointStore? = null
) {
    private data class Entry(
        @Volatile var task: BrowserAgentTask,
        val boundMode: TabMode,
        val boundTabId: String,
        val boundEngineIdentity: Any,
        var normalPermission: NormalBrowserAgentPermission,
        val cancellationFlag: AtomicBoolean = AtomicBoolean(false),
        var pendingApprovalToken: String? = null,
        var pendingApprovalDocumentGeneration: Long? = null,
        var lastActionResult: BrowserAgentActionResult? = null,
        var retryCount: Int = 0,
        @Volatile var actionInProgress: Boolean = false,
        @Volatile var planningCancellation: AiRequestCancellation? = null
    )
    private val tasks = ConcurrentHashMap<String, Entry>()

    fun startUserTask(
        userInstruction: String,
        planningContext: BrowserAgentContext,
        untrustedPageContext: String? = null,
        cancellation: AiRequestCancellation = AiRequestCancellation(),
        normalPermission: NormalBrowserAgentPermission = NormalBrowserAgentPermission.BALANCED
    ): BrowserAgentTask {
        val instruction = userInstruction.trim()
        require(instruction.isNotEmpty() && instruction.length <= MAX_INSTRUCTION_LENGTH) {
            "Enter a task between 1 and $MAX_INSTRUCTION_LENGTH characters."
        }
        require(planningContext.isActiveTab && planningContext.isSameEngine &&
            !planningContext.tabId.isNullOrBlank() && planningContext.engineIdentity != null) {
            "AI tasks must be bound to the current active tab and its live engine."
        }
        require(untrustedPageContext == null || untrustedPageContext.length <= MAX_PAGE_CONTEXT_LENGTH) {
            "Page context must not exceed $MAX_PAGE_CONTEXT_LENGTH characters."
        }
        cancellation.throwIfCancelled()
        val plan = planner.plan(instruction, planningContext, untrustedPageContext, cancellation)
        cancellation.throwIfCancelled()
        val frozenSteps = Collections.unmodifiableList(plan.steps.map { action ->
            action.copy(arguments = Collections.unmodifiableMap(LinkedHashMap(action.arguments)))
        })
        val task = BrowserAgentTask(
            summary = plan.clarification ?: plan.summary,
            steps = frozenSteps,
            status = if (plan.clarification != null) BrowserAgentTaskStatus.NEEDS_CLARIFICATION else BrowserAgentTaskStatus.READY,
            userInstruction = instruction,
            normalPermission = normalPermission
        )
        tasks[task.id] = Entry(task, planningContext.mode, planningContext.tabId!!, planningContext.engineIdentity!!, normalPermission)
        if (task.status == BrowserAgentTaskStatus.READY) checkpointStore?.save(task, planningContext.tabId!!, planningContext.mode)
        return task
    }

    fun getTask(taskId: String): BrowserAgentTask? = tasks[taskId]?.let { entry ->
        synchronized(entry) { entry.task }
    }

    fun restoreCheckpoint(context: BrowserAgentContext): BrowserAgentTask? {
        if (context.mode != TabMode.NORMAL || !context.isActiveTab || !context.isSameEngine || context.tabId.isNullOrBlank() || context.engineIdentity == null) return null
        val task = checkpointStore?.load(context.tabId) ?: return null
        tasks[task.id] = Entry(task, context.mode, context.tabId, context.engineIdentity, task.normalPermission)
        return task
    }


    fun recordResearchSource(taskId: String, source: BrowserAgentResearchSource): Boolean {
        val entry = tasks[taskId] ?: return false
        synchronized(entry) {
            if (entry.task.status in setOf(BrowserAgentTaskStatus.CANCELLED, BrowserAgentTaskStatus.FAILED)) return false
            val url = source.url.trim().take(1_000)
            if (!url.startsWith("https://") && !url.startsWith("http://")) return false
            val clean = BrowserAgentResearchSource(url, BrowserAgentSensitiveDataPolicy.redactPageText(source.text).take(3_000))
            val sources = (entry.task.researchSources.filterNot { it.url == clean.url } + clean).takeLast(6)
            entry.task = entry.task.copy(researchSources = sources)
            if (entry.task.status != BrowserAgentTaskStatus.COMPLETED) {
                runCatching { checkpointStore?.save(entry.task, entry.boundTabId, entry.boundMode) }
            }
            return true
        }
    }

    fun prepareNextStep(
        taskId: String,
        context: BrowserAgentContext,
        normalPermission: NormalBrowserAgentPermission = NormalBrowserAgentPermission.BALANCED
    ): BrowserAgentStepGate {
        val entry = tasks[taskId] ?: return missingTask()
        val resumeTask = synchronized(entry) {
            if (normalPermission == NormalBrowserAgentPermission.CONFIRM_EVERY_ACTION) {
                entry.normalPermission = NormalBrowserAgentPermission.CONFIRM_EVERY_ACTION
                entry.task = entry.task.copy(normalPermission = NormalBrowserAgentPermission.CONFIRM_EVERY_ACTION)
                if (runCatching { checkpointStore?.save(entry.task, entry.boundTabId, entry.boundMode) }.isFailure) {
                    return failCheckpoint(entry, "Nova could not persist the strict approval setting. No action was run.")
                }
            }
            if (entry.task.status == BrowserAgentTaskStatus.COMPLETED) {
                return gate(BrowserAgentGateStatus.COMPLETED, entry.task)
            }
            if (entry.actionInProgress) {
                return gate(BrowserAgentGateStatus.ACTION_IN_PROGRESS, entry.task,
                    message = "A browser action is already running for this task.")
            }
            if (!matchesBoundTarget(entry, context)) return failTargetChanged(entry)
            if (entry.cancellationFlag.get()) {
                entry.pendingApprovalToken = null
                entry.pendingApprovalDocumentGeneration = null
                entry.task = entry.task.copy(status = BrowserAgentTaskStatus.CANCELLED)
                return gate(BrowserAgentGateStatus.CANCELLED, entry.task)
            }
            if (entry.task.status == BrowserAgentTaskStatus.AWAITING_CONFIRMATION) {
                if (entry.pendingApprovalDocumentGeneration == context.documentGeneration) {
                    return gate(BrowserAgentGateStatus.NEEDS_CONFIRMATION, entry.task, entry.task.currentAction, entry.pendingApprovalToken)
                }
                entry.pendingApprovalToken = null
                entry.pendingApprovalDocumentGeneration = null
                entry.task = entry.task.copy(status = BrowserAgentTaskStatus.READY)
            }
            if (entry.task.requiresResumeObservation &&
                entry.normalPermission == NormalBrowserAgentPermission.CONFIRM_EVERY_ACTION) {
                if (context.isOneVpnEnabled) {
                    return failCheckpoint(entry, "AI page observation is disabled while 1VPN is active. No saved action was resumed.")
                }
                val saved = entry.task
                val observationAction = BrowserAgentAction(
                    type = BrowserAgentActionType.EXTRACT_PAGE_TEXT,
                    description = "Read the current page to safely resume this task",
                    arguments = mapOf(INTERNAL_REPLAN_OBSERVATION_ARGUMENT to "true")
                )
                val completed = saved.completedActions
                val remaining = saved.steps.drop(saved.nextStepIndex)
                entry.task = saved.copy(
                    steps = completed + observationAction + remaining,
                    nextStepIndex = completed.size,
                    completedActions = completed,
                    requiresResumeObservation = false,
                    status = BrowserAgentTaskStatus.READY
                )
                if (runCatching { checkpointStore?.save(entry.task, entry.boundTabId, entry.boundMode) }.isFailure) {
                    return failCheckpoint(entry, "Nova could not persist the approved page-observation checkpoint. No action was run.")
                }
            }
            val task = entry.task
            if (!task.requiresResumeObservation) null
            else {
                if (task.replanCount >= MAX_REPLANS) {
                    return failCheckpoint(entry, "Nova reached its safe resume limit. No saved action was run.")
                }
                entry.planningCancellation = AiRequestCancellation()
                entry.actionInProgress = true
                task
            }
        }

        if (resumeTask != null) {
            val resumeCancellation = entry.planningCancellation
                ?: return synchronized(entry) { failCheckpoint(entry, "Nova could not start safe checkpoint recovery.") }
            if (context.isOneVpnEnabled) return synchronized(entry) {
                entry.planningCancellation = null
                entry.actionInProgress = false
                failCheckpoint(entry, "AI page observation is disabled while 1VPN is active. No saved action was resumed.")
            }
            val observed = runCatching {
                controlApi.execute(
                    BrowserAgentAction(type = BrowserAgentActionType.EXTRACT_PAGE_TEXT, description = "Verify page before resuming"),
                    context,
                    BrowserAgentCancellationSignal(entry.cancellationFlag)
                )
            }.getOrNull()?.takeIf { it.succeeded }?.details?.get("untrustedPageText")
            if (entry.cancellationFlag.get()) {
                synchronized(entry) {
                    entry.planningCancellation = null
                    entry.actionInProgress = false
                    entry.task = resumeTask.copy(status = BrowserAgentTaskStatus.CANCELLED)
                    checkpointStore?.clear(entry.boundTabId)
                    return gate(BrowserAgentGateStatus.CANCELLED, entry.task)
                }
            }
            if (observed.isNullOrBlank()) {
                synchronized(entry) {
                    entry.planningCancellation = null
                    entry.actionInProgress = false
                    return failCheckpoint(entry, "Nova could not verify the current page. No saved action was resumed.")
                }
            }
            val refreshed = try {
                planner.replan(resumeTask.userInstruction, resumeTask.completedActions, context, observed, resumeCancellation)
            } catch (error: Exception) {
                synchronized(entry) {
                    entry.planningCancellation = null
                    entry.actionInProgress = false
                    if (entry.cancellationFlag.get() || resumeCancellation.isCancelled) {
                        entry.task = resumeTask.copy(status = BrowserAgentTaskStatus.CANCELLED)
                        checkpointStore?.clear(entry.boundTabId)
                        return gate(BrowserAgentGateStatus.CANCELLED, entry.task)
                    }
                    return failCheckpoint(entry, "Nova could not safely replan: ${error.message ?: "Planning failed."}")
                }
            }
            synchronized(entry) {
                entry.planningCancellation = null
                entry.actionInProgress = false
                if (entry.cancellationFlag.get() || resumeCancellation.isCancelled) {
                    entry.task = resumeTask.copy(status = BrowserAgentTaskStatus.CANCELLED)
                    checkpointStore?.clear(entry.boundTabId)
                    return gate(BrowserAgentGateStatus.CANCELLED, entry.task)
                }
                if (!matchesBoundTarget(entry, context)) return failTargetChanged(entry)
                if (entry.task.id != resumeTask.id || !entry.task.requiresResumeObservation) {
                    return failCheckpoint(entry, "The saved task changed during recovery. No action was resumed.")
                }
                if (refreshed.clarification != null) {
                    entry.task = resumeTask.copy(
                        status = BrowserAgentTaskStatus.NEEDS_CLARIFICATION,
                        summary = refreshed.clarification,
                        requiresResumeObservation = false
                    )
                    checkpointStore?.save(entry.task, entry.boundTabId, entry.boundMode)
                    return gate(BrowserAgentGateStatus.NEEDS_CLARIFICATION, entry.task, message = refreshed.clarification)
                }
                val remainingBudget = (MAX_ACTIONS - resumeTask.completedActions.size).coerceAtLeast(0)
                if (refreshed.steps.size > remainingBudget) {
                    return failCheckpoint(entry, "The refreshed plan exceeds Nova's remaining action budget. No partial plan was marked complete.")
                }
                val remaining = refreshed.steps
                val recovered = resumeTask.copy(
                    steps = resumeTask.completedActions + remaining,
                    nextStepIndex = resumeTask.completedActions.size,
                    status = if (remaining.isEmpty()) BrowserAgentTaskStatus.COMPLETED else BrowserAgentTaskStatus.READY,
                    requiresResumeObservation = false,
                    replanCount = resumeTask.replanCount + 1
                )
                entry.task = recovered
                if (recovered.status == BrowserAgentTaskStatus.COMPLETED) {
                    checkpointStore?.clear(entry.boundTabId)
                    return gate(BrowserAgentGateStatus.COMPLETED, recovered)
                }
                checkpointStore?.save(recovered, entry.boundTabId, entry.boundMode)
            }
        }

        synchronized(entry) {
            if (entry.task.status == BrowserAgentTaskStatus.COMPLETED) return gate(BrowserAgentGateStatus.COMPLETED, entry.task)
            if (entry.actionInProgress) {
                return gate(BrowserAgentGateStatus.ACTION_IN_PROGRESS, entry.task,
                    message = "A browser action is already running for this task.")
            }
            if (!matchesBoundTarget(entry, context)) return failTargetChanged(entry)
            if (entry.cancellationFlag.get()) {
                entry.pendingApprovalToken = null
                entry.pendingApprovalDocumentGeneration = null
                entry.task = entry.task.copy(status = BrowserAgentTaskStatus.CANCELLED)
                return gate(BrowserAgentGateStatus.CANCELLED, entry.task)
            }
            if (entry.task.status == BrowserAgentTaskStatus.AWAITING_CONFIRMATION) {
                if (entry.pendingApprovalDocumentGeneration == context.documentGeneration) {
                    return gate(BrowserAgentGateStatus.NEEDS_CONFIRMATION, entry.task, entry.task.currentAction, entry.pendingApprovalToken)
                }
                entry.pendingApprovalToken = null
                entry.pendingApprovalDocumentGeneration = null
                entry.task = entry.task.copy(status = BrowserAgentTaskStatus.READY)
            }
            val task = entry.task
            when (task.status) {
                BrowserAgentTaskStatus.NEEDS_CLARIFICATION ->
                    return gate(BrowserAgentGateStatus.NEEDS_CLARIFICATION, task, message = task.summary)
                BrowserAgentTaskStatus.AWAITING_CONFIRMATION ->
                    return gate(BrowserAgentGateStatus.NEEDS_CONFIRMATION, task, task.currentAction, entry.pendingApprovalToken)
                BrowserAgentTaskStatus.COMPLETED -> return gate(BrowserAgentGateStatus.COMPLETED, task)
                BrowserAgentTaskStatus.CANCELLED -> return gate(BrowserAgentGateStatus.CANCELLED, task)
                BrowserAgentTaskStatus.FAILED ->
                    return gate(BrowserAgentGateStatus.FAILED, task, message = task.failureMessage)
                BrowserAgentTaskStatus.READY -> Unit
            }
            val action = task.currentAction
                ?: return gate(BrowserAgentGateStatus.COMPLETED, task.copy(status = BrowserAgentTaskStatus.COMPLETED))
            when (permissionPolicy.decide(action, context, entry.normalPermission)) {
                BrowserAgentPermissionDecision.DENY -> return failTargetChanged(entry, action)
                BrowserAgentPermissionDecision.REQUIRE_CONFIRMATION -> {
                    val token = UUID.randomUUID().toString()
                    entry.pendingApprovalToken = token
                    entry.pendingApprovalDocumentGeneration = context.documentGeneration
                    entry.task = task.copy(status = BrowserAgentTaskStatus.AWAITING_CONFIRMATION)
                    checkpointStore?.save(entry.task, entry.boundTabId, entry.boundMode)
                    return gate(BrowserAgentGateStatus.NEEDS_CONFIRMATION, entry.task, action, token)
                }
                BrowserAgentPermissionDecision.ALLOW -> return executeOne(entry, action, context)
            }
        }
    }

    fun approveAndExecute(
        taskId: String,
        confirmationToken: String,
        context: BrowserAgentContext
    ): BrowserAgentStepGate {
        val entry = tasks[taskId] ?: return missingTask()
        synchronized(entry) {
            if (entry.actionInProgress) {
                return gate(BrowserAgentGateStatus.ACTION_IN_PROGRESS, entry.task,
                    message = "A browser action is already running for this task.")
            }
            if (!matchesBoundTarget(entry, context)) return failTargetChanged(entry)
            if (entry.cancellationFlag.get() || entry.task.status == BrowserAgentTaskStatus.CANCELLED) {
                return gate(BrowserAgentGateStatus.CANCELLED, entry.task)
            }
            if (entry.task.status != BrowserAgentTaskStatus.AWAITING_CONFIRMATION ||
                confirmationToken.isBlank() || entry.pendingApprovalToken != confirmationToken
            ) {
                return gate(BrowserAgentGateStatus.INVALID_APPROVAL, entry.task,
                    message = "This approval is invalid, expired, or already used.")
            }
            if (entry.pendingApprovalDocumentGeneration != context.documentGeneration) {
                entry.pendingApprovalToken = null
                entry.pendingApprovalDocumentGeneration = null
                entry.task = entry.task.copy(status = BrowserAgentTaskStatus.READY)
                return prepareNextStep(taskId, context, entry.normalPermission)
            }
            entry.pendingApprovalToken = null
            entry.pendingApprovalDocumentGeneration = null
            val action = entry.task.currentAction
                ?: return gate(BrowserAgentGateStatus.FAILED, entry.task, message = "The action no longer exists.")
            if (permissionPolicy.decide(action, context, entry.normalPermission) ==
                BrowserAgentPermissionDecision.DENY
            ) return failTargetChanged(entry, action)
            return executeOne(entry, action, context)
        }
    }

    /** Retry exactly once, and only when the engine guarantees that dispatch never began. */
    fun retryFailedAction(taskId: String, context: BrowserAgentContext): BrowserAgentStepGate {
        val entry = tasks[taskId] ?: return missingTask()
        synchronized(entry) {
            if (entry.actionInProgress) {
                return gate(BrowserAgentGateStatus.ACTION_IN_PROGRESS, entry.task,
                    message = "A browser action is already running for this task.")
            }
            if (!matchesBoundTarget(entry, context)) return failTargetChanged(entry)
            if (entry.cancellationFlag.get() || entry.task.status == BrowserAgentTaskStatus.CANCELLED) {
                return gate(BrowserAgentGateStatus.CANCELLED, entry.task)
            }
            if (entry.task.status != BrowserAgentTaskStatus.FAILED) {
                return gate(BrowserAgentGateStatus.FAILED, entry.task,
                    message = "There is no failed browser action available to retry.")
            }
            val action = entry.task.currentAction ?: return gate(BrowserAgentGateStatus.FAILED, entry.task,
                message = "The failed action is no longer available.")
            val result = entry.lastActionResult ?: return gate(BrowserAgentGateStatus.FAILED, entry.task,
                action, message = "Nova cannot verify that the failed action was not started. It will not retry it.")
            if (!BrowserAgentRecoveryPolicy.canRetry(result, entry.retryCount)) {
                return gate(BrowserAgentGateStatus.FAILED, entry.task, action, result = result,
                    message = "Nova cannot safely retry this action because its outcome is unknown or its one retry was already used.")
            }
            entry.retryCount += 1
            entry.lastActionResult = null
            entry.task = entry.task.copy(status = BrowserAgentTaskStatus.READY, failureMessage = null)
            // This creates a new approval token for Private/Guest and sensitive Normal actions.
            return prepareNextStep(taskId, context, entry.normalPermission)
        }
    }

    fun rejectAndStop(taskId: String, confirmationToken: String): BrowserAgentStepGate {
        val entry = tasks[taskId] ?: return missingTask()
        synchronized(entry) {
            if (entry.task.status != BrowserAgentTaskStatus.AWAITING_CONFIRMATION ||
                confirmationToken.isBlank() || entry.pendingApprovalToken != confirmationToken
            ) {
                return gate(BrowserAgentGateStatus.INVALID_APPROVAL, entry.task,
                    message = "This approval is invalid, expired, or already used.")
            }
            entry.cancellationFlag.set(true)
            entry.pendingApprovalToken = null
            entry.pendingApprovalDocumentGeneration = null
            entry.task = entry.task.copy(status = BrowserAgentTaskStatus.CANCELLED)
            checkpointStore?.clear(entry.boundTabId)
            return gate(BrowserAgentGateStatus.CANCELLED, entry.task, entry.task.currentAction)
        }
    }

    fun cancelTask(taskId: String): BrowserAgentTask? {
        val entry = tasks[taskId] ?: return null
        entry.cancellationFlag.set(true)
        entry.planningCancellation?.cancel()
        if (entry.actionInProgress) return entry.task.copy(status = BrowserAgentTaskStatus.CANCELLED)
        synchronized(entry) {
            if (entry.task.status == BrowserAgentTaskStatus.COMPLETED) return entry.task
            entry.pendingApprovalToken = null
            entry.pendingApprovalDocumentGeneration = null
            if (entry.actionInProgress) return entry.task.copy(status = BrowserAgentTaskStatus.CANCELLED)
            entry.task = entry.task.copy(status = BrowserAgentTaskStatus.CANCELLED)
            checkpointStore?.clear(entry.boundTabId)
            return entry.task
        }
    }

    private fun failCheckpoint(entry: Entry, message: String): BrowserAgentStepGate {
        entry.task = entry.task.copy(status = BrowserAgentTaskStatus.FAILED, failureMessage = message)
        return gate(BrowserAgentGateStatus.FAILED, entry.task, message = message)
    }

    private fun matchesBoundTarget(entry: Entry, context: BrowserAgentContext): Boolean =
        context.isActiveTab && context.isSameEngine &&
            context.mode == entry.boundMode &&
            context.tabId == entry.boundTabId &&
            context.engineIdentity === entry.boundEngineIdentity

    private fun failTargetChanged(entry: Entry, action: BrowserAgentAction? = entry.task.currentAction): BrowserAgentStepGate {
        entry.pendingApprovalToken = null
        entry.pendingApprovalDocumentGeneration = null
        entry.task = entry.task.copy(
            status = BrowserAgentTaskStatus.FAILED,
            failureMessage = "The active tab, browsing mode, or engine instance changed. The task was stopped."
        )
        return gate(BrowserAgentGateStatus.FAILED, entry.task, action, message = entry.task.failureMessage)
    }

    private fun executeOne(
        entry: Entry,
        action: BrowserAgentAction,
        context: BrowserAgentContext
    ): BrowserAgentStepGate {
        if (entry.cancellationFlag.get()) {
            entry.task = entry.task.copy(status = BrowserAgentTaskStatus.CANCELLED)
            return gate(BrowserAgentGateStatus.CANCELLED, entry.task, action)
        }
        if (entry.boundMode == TabMode.NORMAL && checkpointStore != null) {
            try { checkpointStore.save(entry.task, entry.boundTabId, entry.boundMode, dispatching = true) }
            catch (_: Exception) { return failCheckpoint(entry, "Secure checkpoint failed; Nova did not dispatch this action.") }
        }
        entry.actionInProgress = true
        try {
            val signal = BrowserAgentCancellationSignal(entry.cancellationFlag)
            val result = runCatching { controlApi.execute(action, context, signal) }
                .getOrElse { BrowserAgentActionResult(
                    false,
                    "The browser action raised an error after dispatch may have started. It may have taken effect. Check the page before retrying.",
                    mapOf("outcome" to "unknown")
                ) }
            if (entry.cancellationFlag.get()) {
                entry.pendingApprovalToken = null
                entry.pendingApprovalDocumentGeneration = null
                entry.task = entry.task.copy(status = BrowserAgentTaskStatus.CANCELLED)
                return gate(BrowserAgentGateStatus.CANCELLED, entry.task, action, result = result)
            }
            if (!result.succeeded) {
                val recordedResult = when {
                    result.details["outcome"] == "unknown" -> result.copy(
                        message = result.message + " The action outcome is unknown; Nova will not resume it automatically."
                    )
                    result.details["outcome"] == "not_started" &&
                        entry.retryCount >= BrowserAgentRecoveryPolicy.MAX_RETRIES_PER_ACTION ->
                        result.copy(details = result.details + ("retryAllowed" to "false"))
                    else -> result
                }
                entry.lastActionResult = recordedResult
                entry.task = entry.task.copy(status = BrowserAgentTaskStatus.FAILED, failureMessage = recordedResult.message)
                checkpointStore?.save(entry.task, entry.boundTabId, entry.boundMode)
                return gate(BrowserAgentGateStatus.FAILED, entry.task, action, result = recordedResult, message = recordedResult.message)
            }
            entry.lastActionResult = null
            entry.retryCount = 0
            val isReplanObservation = isReplanObservationAction(action)
            val completed = entry.task.completedActions + action
            val nextIndex = entry.task.nextStepIndex + 1
            var completedForTask = if (isReplanObservation) entry.task.completedActions else completed
            var remaining = entry.task.steps.drop(nextIndex)
            var replanned = false
            fun failAfterSuccessfulAction(message: String): BrowserAgentStepGate {
                val confirmed = entry.task.copy(
                    steps = completedForTask + remaining,
                    nextStepIndex = completedForTask.size,
                    completedActions = completedForTask,
                    status = BrowserAgentTaskStatus.FAILED,
                    failureMessage = message
                )
                entry.task = confirmed
                val store = checkpointStore
                if (entry.boundMode == TabMode.NORMAL && store != null) {
                    val saved = runCatching {
                        store.save(confirmed, entry.boundTabId, entry.boundMode, dispatching = false)
                    }.isSuccess
                    if (!saved) entry.task = confirmed.copy(
                        failureMessage = message + " Confirmed progress could not be saved securely; Nova will not replay the last action automatically."
                    )
                }
                return gate(BrowserAgentGateStatus.FAILED, entry.task, message = entry.task.failureMessage)
            }
            val shouldReplan = isReplanObservation || (remaining.isNotEmpty() && action.type in REPLAN_AFTER)
            if (shouldReplan) {
                if (entry.task.replanCount >= MAX_REPLANS) {
                    return failAfterSuccessfulAction("Nova reached its safe replanning limit. Remaining stale actions were stopped.")
                }
                if (context.isOneVpnEnabled) {
                    return failAfterSuccessfulAction("AI page observation is disabled while 1VPN is active. Remaining actions were stopped without sending page content to the provider.")
                }
                if (!isReplanObservation && (context.mode != TabMode.NORMAL ||
                        entry.normalPermission == NormalBrowserAgentPermission.CONFIRM_EVERY_ACTION)) {
                    val observationAction = BrowserAgentAction(
                        type = BrowserAgentActionType.EXTRACT_PAGE_TEXT,
                        description = "Read the current page to refresh the task plan",
                        arguments = mapOf(INTERNAL_REPLAN_OBSERVATION_ARGUMENT to "true")
                    )
                    entry.task = entry.task.copy(
                        steps = completed + observationAction + remaining,
                        nextStepIndex = completed.size,
                        completedActions = completed,
                        status = BrowserAgentTaskStatus.READY
                    )
                    checkpointStore?.save(entry.task, entry.boundTabId, entry.boundMode)
                    return gate(BrowserAgentGateStatus.ACTION_EXECUTED, entry.task, action, result = result,
                        message = "The next step requires separate approval to read the page before Nova replans.")
                }
                val observationContext = context.copy(
                    documentGeneration = (context.engineIdentity as? BrowserEngine)?.documentGeneration ?: context.documentGeneration
                )
                val observation = if (isReplanObservation) {
                    result.details["untrustedPageText"]
                } else {
                    runCatching {
                        controlApi.execute(BrowserAgentAction(type = BrowserAgentActionType.EXTRACT_PAGE_TEXT,
                            description = "Observe latest page before replanning"), observationContext, signal)
                    }.getOrNull()?.takeIf { it.succeeded }?.details?.get("untrustedPageText")
                }
                if (observation.isNullOrBlank()) {
                    return failAfterSuccessfulAction("Nova could not verify the page after the last action. Remaining actions were stopped.")
                }
                if (entry.cancellationFlag.get()) {
                    entry.task = entry.task.copy(status = BrowserAgentTaskStatus.CANCELLED)
                    checkpointStore?.clear(entry.boundTabId)
                    return gate(BrowserAgentGateStatus.CANCELLED, entry.task, action, result = result)
                }
                val replanCancellation = AiRequestCancellation()
                entry.planningCancellation = replanCancellation
                if (entry.cancellationFlag.get()) replanCancellation.cancel()
                val fresh = try {
                    planner.replan(entry.task.userInstruction, completedForTask, observationContext, observation, replanCancellation)
                } catch (error: Exception) {
                    if (entry.cancellationFlag.get() || replanCancellation.isCancelled) {
                        entry.task = entry.task.copy(status = BrowserAgentTaskStatus.CANCELLED)
                        checkpointStore?.clear(entry.boundTabId)
                        return gate(BrowserAgentGateStatus.CANCELLED, entry.task, action, result = result)
                    }
                    return failAfterSuccessfulAction("Nova could not safely replan from the latest page: ${error.message ?: "Planning failed."}")
                } finally {
                    if (entry.planningCancellation === replanCancellation) entry.planningCancellation = null
                }
                if (entry.cancellationFlag.get() || replanCancellation.isCancelled) {
                    entry.task = entry.task.copy(status = BrowserAgentTaskStatus.CANCELLED)
                    checkpointStore?.clear(entry.boundTabId)
                    return gate(BrowserAgentGateStatus.CANCELLED, entry.task, action, result = result)
                }
                if (fresh.clarification != null) {
                    entry.task = entry.task.copy(
                        steps = completedForTask + remaining,
                        nextStepIndex = completedForTask.size,
                        completedActions = completedForTask,
                        status = BrowserAgentTaskStatus.NEEDS_CLARIFICATION,
                        summary = fresh.clarification,
                        replanCount = entry.task.replanCount + 1
                    )
                    checkpointStore?.save(entry.task, entry.boundTabId, entry.boundMode)
                    return gate(BrowserAgentGateStatus.NEEDS_CLARIFICATION, entry.task, action, result = result, message = fresh.clarification)
                }
                val remainingBudget = (MAX_ACTIONS - completedForTask.size).coerceAtLeast(0)
                if (fresh.steps.size > remainingBudget) {
                    return failAfterSuccessfulAction("The refreshed plan exceeds Nova's remaining action budget. No requested step was silently dropped.")
                }
                remaining = fresh.steps
                replanned = true
            }
            val nextStatus = if (remaining.isEmpty()) BrowserAgentTaskStatus.COMPLETED else BrowserAgentTaskStatus.READY
            entry.task = entry.task.copy(
                steps = completedForTask + remaining,
                nextStepIndex = completedForTask.size,
                completedActions = completedForTask,
                status = nextStatus,
                replanCount = entry.task.replanCount + if (replanned) 1 else 0
            )
            if (nextStatus == BrowserAgentTaskStatus.COMPLETED) checkpointStore?.clear(entry.boundTabId)
            else checkpointStore?.save(entry.task, entry.boundTabId, entry.boundMode)
            return gate(if (nextStatus == BrowserAgentTaskStatus.COMPLETED) BrowserAgentGateStatus.COMPLETED else BrowserAgentGateStatus.ACTION_EXECUTED,
                entry.task, action, result = result,
                message = if (replanned) "Page changed; Nova replanned remaining actions from fresh content." else null)
        } finally {
            entry.actionInProgress = false
        }
    }

    private fun isReplanObservationAction(action: BrowserAgentAction): Boolean =
        action.type == BrowserAgentActionType.EXTRACT_PAGE_TEXT && action.arguments[INTERNAL_REPLAN_OBSERVATION_ARGUMENT] == "true"

    private fun gate(
        status: BrowserAgentGateStatus, task: BrowserAgentTask?, action: BrowserAgentAction? = null,
        token: String? = null, result: BrowserAgentActionResult? = null, message: String? = null
    ) = BrowserAgentStepGate(status, task, action, token, result, message)

    private fun missingTask() = gate(BrowserAgentGateStatus.FAILED, null, message = "The requested task does not exist.")
    private companion object {
        const val MAX_INSTRUCTION_LENGTH = 4_000
        const val MAX_PAGE_CONTEXT_LENGTH = 12_000
        const val MAX_ACTIONS = 20
        const val MAX_REPLANS = 10
        const val INTERNAL_REPLAN_OBSERVATION_ARGUMENT = "__novaReplanObservation"
        val REPLAN_AFTER = setOf(BrowserAgentActionType.NAVIGATE, BrowserAgentActionType.SEARCH_WEB, BrowserAgentActionType.CLICK,
            BrowserAgentActionType.TYPE_TEXT, BrowserAgentActionType.SCROLL, BrowserAgentActionType.GO_BACK,
            BrowserAgentActionType.GO_FORWARD, BrowserAgentActionType.RELOAD, BrowserAgentActionType.SUBMIT_FORM)
    }
}
