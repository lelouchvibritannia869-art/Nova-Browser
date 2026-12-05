package com.nova.browser.ai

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
    private val permissionPolicy: BrowserAgentPermissionPolicy = BrowserAgentPermissionPolicy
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
        @Volatile var actionInProgress: Boolean = false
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
            status = if (plan.clarification != null) BrowserAgentTaskStatus.NEEDS_CLARIFICATION
            else BrowserAgentTaskStatus.READY
        )
        tasks[task.id] = Entry(task, planningContext.mode, planningContext.tabId!!, planningContext.engineIdentity!!, normalPermission)
        return task
    }

    fun getTask(taskId: String): BrowserAgentTask? = tasks[taskId]?.let { entry ->
        synchronized(entry) { entry.task }
    }

    fun prepareNextStep(
        taskId: String,
        context: BrowserAgentContext,
        normalPermission: NormalBrowserAgentPermission = NormalBrowserAgentPermission.BALANCED
    ): BrowserAgentStepGate {
        val entry = tasks[taskId] ?: return missingTask()
        synchronized(entry) {
            if (normalPermission == NormalBrowserAgentPermission.CONFIRM_EVERY_ACTION) {
                entry.normalPermission = NormalBrowserAgentPermission.CONFIRM_EVERY_ACTION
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
            return gate(BrowserAgentGateStatus.CANCELLED, entry.task, entry.task.currentAction)
        }
    }

    fun cancelTask(taskId: String): BrowserAgentTask? {
        val entry = tasks[taskId] ?: return null
        entry.cancellationFlag.set(true)
        if (entry.actionInProgress) return entry.task.copy(status = BrowserAgentTaskStatus.CANCELLED)
        synchronized(entry) {
            if (entry.task.status == BrowserAgentTaskStatus.COMPLETED) return entry.task
            entry.pendingApprovalToken = null
            entry.pendingApprovalDocumentGeneration = null
            if (entry.actionInProgress) return entry.task.copy(status = BrowserAgentTaskStatus.CANCELLED)
            entry.task = entry.task.copy(status = BrowserAgentTaskStatus.CANCELLED)
            return entry.task
        }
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
                val recordedResult = if (result.details["outcome"] == "not_started" &&
                    entry.retryCount >= BrowserAgentRecoveryPolicy.MAX_RETRIES_PER_ACTION
                ) result.copy(details = result.details + ("retryAllowed" to "false")) else result
                entry.lastActionResult = recordedResult
                entry.task = entry.task.copy(status = BrowserAgentTaskStatus.FAILED, failureMessage = recordedResult.message)
                return gate(BrowserAgentGateStatus.FAILED, entry.task, action, result = recordedResult, message = recordedResult.message)
            }
            entry.lastActionResult = null
            entry.retryCount = 0
            val nextIndex = entry.task.nextStepIndex + 1
            val nextStatus = if (nextIndex >= entry.task.steps.size) BrowserAgentTaskStatus.COMPLETED
            else BrowserAgentTaskStatus.READY
            entry.task = entry.task.copy(nextStepIndex = nextIndex, status = nextStatus)
            return gate(
                if (nextStatus == BrowserAgentTaskStatus.COMPLETED) BrowserAgentGateStatus.COMPLETED
                else BrowserAgentGateStatus.ACTION_EXECUTED,
                entry.task, action, result = result
            )
        } finally {
            entry.actionInProgress = false
        }
    }

    private fun gate(
        status: BrowserAgentGateStatus, task: BrowserAgentTask?, action: BrowserAgentAction? = null,
        token: String? = null, result: BrowserAgentActionResult? = null, message: String? = null
    ) = BrowserAgentStepGate(status, task, action, token, result, message)

    private fun missingTask() = gate(BrowserAgentGateStatus.FAILED, null, message = "The requested task does not exist.")
    private companion object {
        const val MAX_INSTRUCTION_LENGTH = 4_000
        const val MAX_PAGE_CONTEXT_LENGTH = 12_000
    }
}
