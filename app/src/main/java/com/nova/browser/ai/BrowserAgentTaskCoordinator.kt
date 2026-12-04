package com.nova.browser.ai

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * In-memory task coordinator. Tasks are created only through startUserTask and are never scheduled
 * or persisted. It executes at most one action per call, so every Private/Guest action gets a new gate.
 */
class BrowserAgentTaskCoordinator(
    private val planner: BrowserAgentPlanner,
    private val controlApi: BrowserAgentControlApi,
    private val permissionPolicy: BrowserAgentPermissionPolicy = BrowserAgentPermissionPolicy
) {
    private data class Entry(
        var task: BrowserAgentTask,
        val cancellationFlag: AtomicBoolean = AtomicBoolean(false),
        var pendingApprovalToken: String? = null
    )
    private val tasks = ConcurrentHashMap<String, Entry>()

    /** The only task-creation entry point; invoke it only in response to a direct user instruction. */
    fun startUserTask(userInstruction: String, planningContext: BrowserAgentContext): BrowserAgentTask {
        val instruction = userInstruction.trim()
        require(instruction.isNotEmpty() && instruction.length <= MAX_INSTRUCTION_LENGTH) {
            "Enter a task between 1 and $MAX_INSTRUCTION_LENGTH characters."
        }
        val plan = planner.plan(instruction, planningContext)
        val status = if (plan.clarification != null) BrowserAgentTaskStatus.NEEDS_CLARIFICATION
        else BrowserAgentTaskStatus.READY
        val task = BrowserAgentTask(
            summary = plan.clarification ?: plan.summary,
            steps = plan.steps.toList(),
            status = status
        )
        tasks[task.id] = Entry(task)
        return task
    }

    fun getTask(taskId: String): BrowserAgentTask? = tasks[taskId]?.let { entry ->
        synchronized(entry) { entry.task }
    }

    /** Prepares exactly one next action. Private/Guest actions always return a fresh approval token. */
    fun prepareNextStep(
        taskId: String,
        context: BrowserAgentContext,
        normalPermission: NormalBrowserAgentPermission = NormalBrowserAgentPermission.BALANCED
    ): BrowserAgentStepGate {
        val entry = tasks[taskId] ?: return missingTask()
        synchronized(entry) {
            if (entry.cancellationFlag.get()) {
                entry.pendingApprovalToken = null
                entry.task = entry.task.copy(status = BrowserAgentTaskStatus.CANCELLED)
                return gate(BrowserAgentGateStatus.CANCELLED, entry.task)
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
            when (permissionPolicy.decide(action, context, normalPermission)) {
                BrowserAgentPermissionDecision.DENY -> {
                    entry.task = task.copy(
                        status = BrowserAgentTaskStatus.FAILED,
                        failureMessage = "The active tab or browser engine changed. The task was stopped."
                    )
                    return gate(BrowserAgentGateStatus.FAILED, entry.task, action, message = entry.task.failureMessage)
                }
                BrowserAgentPermissionDecision.REQUIRE_CONFIRMATION -> {
                    val token = UUID.randomUUID().toString()
                    entry.pendingApprovalToken = token
                    entry.task = task.copy(status = BrowserAgentTaskStatus.AWAITING_CONFIRMATION)
                    return gate(BrowserAgentGateStatus.NEEDS_CONFIRMATION, entry.task, action, token)
                }
                BrowserAgentPermissionDecision.ALLOW -> return executeOne(entry, action, context)
            }
        }
    }

    /** Consumes approval before execution. A token can never authorize a later action. */
    fun approveAndExecute(
        taskId: String,
        confirmationToken: String,
        context: BrowserAgentContext
    ): BrowserAgentStepGate {
        val entry = tasks[taskId] ?: return missingTask()
        synchronized(entry) {
            if (entry.cancellationFlag.get() || entry.task.status == BrowserAgentTaskStatus.CANCELLED) {
                return gate(BrowserAgentGateStatus.CANCELLED, entry.task)
            }
            if (entry.task.status != BrowserAgentTaskStatus.AWAITING_CONFIRMATION ||
                confirmationToken.isBlank() || entry.pendingApprovalToken != confirmationToken
            ) {
                return gate(BrowserAgentGateStatus.INVALID_APPROVAL, entry.task,
                    message = "This approval is invalid, expired, or already used.")
            }
            entry.pendingApprovalToken = null
            val action = entry.task.currentAction
                ?: return gate(BrowserAgentGateStatus.FAILED, entry.task, message = "The action no longer exists.")
            if (permissionPolicy.decide(action, context, NormalBrowserAgentPermission.BALANCED) ==
                BrowserAgentPermissionDecision.DENY
            ) {
                entry.task = entry.task.copy(
                    status = BrowserAgentTaskStatus.FAILED,
                    failureMessage = "The active tab or browser engine changed. The task was stopped."
                )
                return gate(BrowserAgentGateStatus.FAILED, entry.task, action, message = entry.task.failureMessage)
            }
            return executeOne(entry, action, context)
        }
    }

    /** Rejecting an action stops the complete task; no later action is attempted. */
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
            entry.task = entry.task.copy(status = BrowserAgentTaskStatus.CANCELLED)
            return gate(BrowserAgentGateStatus.CANCELLED, entry.task, entry.task.currentAction)
        }
    }

    fun cancelTask(taskId: String): BrowserAgentTask? {
        val entry = tasks[taskId] ?: return null
        // Set this before taking the monitor so an in-flight handler can observe cancellation immediately.
        entry.cancellationFlag.set(true)
        synchronized(entry) {
            entry.pendingApprovalToken = null
            if (entry.task.status != BrowserAgentTaskStatus.COMPLETED) {
                entry.task = entry.task.copy(status = BrowserAgentTaskStatus.CANCELLED)
            }
            return entry.task
        }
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
        val signal = BrowserAgentCancellationSignal(entry.cancellationFlag)
        val result = runCatching { controlApi.execute(action, context, signal) }
            .getOrElse { BrowserAgentActionResult(false, "The browser action failed safely.") }

        // Cancellation wins over a late handler success; never advance the task after cancellation.
        if (entry.cancellationFlag.get()) {
            entry.pendingApprovalToken = null
            entry.task = entry.task.copy(status = BrowserAgentTaskStatus.CANCELLED)
            return gate(BrowserAgentGateStatus.CANCELLED, entry.task, action, result = result)
        }
        if (!result.succeeded) {
            entry.task = entry.task.copy(status = BrowserAgentTaskStatus.FAILED, failureMessage = result.message)
            return gate(BrowserAgentGateStatus.FAILED, entry.task, action, result = result, message = result.message)
        }
        val nextIndex = entry.task.nextStepIndex + 1
        val nextStatus = if (nextIndex >= entry.task.steps.size) BrowserAgentTaskStatus.COMPLETED
        else BrowserAgentTaskStatus.READY
        entry.task = entry.task.copy(nextStepIndex = nextIndex, status = nextStatus)
        return gate(
            if (nextStatus == BrowserAgentTaskStatus.COMPLETED) BrowserAgentGateStatus.COMPLETED
            else BrowserAgentGateStatus.ACTION_EXECUTED,
            entry.task, action, result = result
        )
    }

    private fun gate(
        status: BrowserAgentGateStatus,
        task: BrowserAgentTask?,
        action: BrowserAgentAction? = null,
        token: String? = null,
        result: BrowserAgentActionResult? = null,
        message: String? = null
    ) = BrowserAgentStepGate(status, task, action, token, result, message)

    private fun missingTask() = gate(
        BrowserAgentGateStatus.FAILED, null, message = "The requested task does not exist."
    )

    private companion object { const val MAX_INSTRUCTION_LENGTH = 4_000 }
}
