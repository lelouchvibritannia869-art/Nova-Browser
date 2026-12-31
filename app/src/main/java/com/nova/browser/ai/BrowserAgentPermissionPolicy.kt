package com.nova.browser.ai

import com.nova.browser.engine.BloodPolicyNative
import com.nova.browser.engine.BloodPolicyRuntime
import com.nova.browser.engine.TabMode

/**
 * Central fail-closed permission policy for every browser action issued by the agent.
 *
 * Blood may strengthen a decision, but it can never weaken the established
 * Kotlin decision. This protects private/Guest confirmation and sensitive
 * action requirements during the staged runtime migration.
 */
object BrowserAgentPermissionPolicy {
    fun decide(
        action: BrowserAgentAction,
        context: BrowserAgentContext,
        normalPermission: NormalBrowserAgentPermission = NormalBrowserAgentPermission.BALANCED
    ): BrowserAgentPermissionDecision {
        val kotlinDecision = when {
            !context.isActiveTab || !context.isSameEngine ->
                BrowserAgentPermissionDecision.DENY

            context.mode == TabMode.PRIVATE ||
                context.mode == TabMode.GUEST ||
                action.arguments["__novaReplanObservation"] == "true" ->
                BrowserAgentPermissionDecision.REQUIRE_CONFIRMATION

            normalPermission == NormalBrowserAgentPermission.CONFIRM_EVERY_ACTION ||
                action.type.requiresConfirmationInNormalMode ->
                BrowserAgentPermissionDecision.REQUIRE_CONFIRMATION

            else -> BrowserAgentPermissionDecision.ALLOW
        }

        val nativeDecision = BloodPolicyRuntime.intOrNull {
            BloodPolicyNative.nativeAgentPermissionDecision(
                context.isActiveTab,
                context.isSameEngine,
                context.mode == TabMode.PRIVATE || context.mode == TabMode.GUEST,
                normalPermission == NormalBrowserAgentPermission.CONFIRM_EVERY_ACTION ||
                    action.type.requiresConfirmationInNormalMode,
                normalPermission == NormalBrowserAgentPermission.CONFIRM_EVERY_ACTION,
                action.arguments["__novaReplanObservation"] == "true"
            )
        }?.let {
            when (it) {
                0 -> BrowserAgentPermissionDecision.ALLOW
                1 -> BrowserAgentPermissionDecision.REQUIRE_CONFIRMATION
                2 -> BrowserAgentPermissionDecision.DENY
                else -> null
            }
        }

        // Restrictiveness order: DENY > REQUIRE_CONFIRMATION > ALLOW.
        // Never let a native result relax a Kotlin safety decision.
        return when {
            kotlinDecision == BrowserAgentPermissionDecision.DENY ||
                nativeDecision == BrowserAgentPermissionDecision.DENY ->
                BrowserAgentPermissionDecision.DENY

            kotlinDecision == BrowserAgentPermissionDecision.REQUIRE_CONFIRMATION ||
                nativeDecision == BrowserAgentPermissionDecision.REQUIRE_CONFIRMATION ->
                BrowserAgentPermissionDecision.REQUIRE_CONFIRMATION

            else -> BrowserAgentPermissionDecision.ALLOW
        }
    }
}
