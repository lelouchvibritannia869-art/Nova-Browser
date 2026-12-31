package com.nova.browser.ai

import com.nova.browser.engine.BloodPolicyNative
import com.nova.browser.engine.BloodPolicyRuntime
import java.util.Collections
import java.util.LinkedHashMap

/** Validated, normalized input passed from the task boundary into the planner. */
internal data class BrowserAgentStartRequest(
    val instruction: String,
    val pageContext: String?
)

/** Keeps task-start validation and immutable plan snapshots outside the coordinator. */
internal object BrowserAgentTaskStartPolicy {
    const val MAX_INSTRUCTION_LENGTH = 4_000
    const val MAX_PAGE_CONTEXT_LENGTH = 12_000

    fun validate(
        userInstruction: String,
        planningContext: BrowserAgentContext,
        untrustedPageContext: String?
    ): BrowserAgentStartRequest {
        val instruction = userInstruction.trim()
        val contextIsValid = planningContext.isActiveTab && planningContext.isSameEngine &&
            !planningContext.tabId.isNullOrBlank() && planningContext.engineIdentity != null
        val bloodAllowed = BloodPolicyRuntime.intOrNull {
            BloodPolicyNative.nativeAgentCanStartTask(
                instruction.isNotEmpty(), instruction.length, contextIsValid,
                untrustedPageContext != null, untrustedPageContext?.length ?: 0
            )
        }?.takeIf { it in 0..1 }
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
        require(bloodAllowed != 0) { "The native policy rejected this AI task start." }
        return BrowserAgentStartRequest(instruction, untrustedPageContext)
    }

    fun freezeSteps(steps: List<BrowserAgentAction>): List<BrowserAgentAction> =
        Collections.unmodifiableList(steps.map { action ->
            action.copy(arguments = Collections.unmodifiableMap(LinkedHashMap(action.arguments)))
        })
}
