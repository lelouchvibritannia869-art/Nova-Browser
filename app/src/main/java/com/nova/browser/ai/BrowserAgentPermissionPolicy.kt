package com.nova.browser.ai

import com.nova.browser.engine.TabMode

/** Central fail-closed permission policy for every browser action issued by the agent. */
object BrowserAgentPermissionPolicy {
    fun decide(
        action: BrowserAgentAction,
        context: BrowserAgentContext,
        normalPermission: NormalBrowserAgentPermission = NormalBrowserAgentPermission.BALANCED
    ): BrowserAgentPermissionDecision {
        if (!context.isActiveTab || !context.isSameEngine) return BrowserAgentPermissionDecision.DENY
        if (context.mode == TabMode.PRIVATE || context.mode == TabMode.GUEST ||
            action.arguments["__novaReplanObservation"] == "true") {
            return BrowserAgentPermissionDecision.REQUIRE_CONFIRMATION
        }
        if (normalPermission == NormalBrowserAgentPermission.CONFIRM_EVERY_ACTION ||
            action.type.requiresConfirmationInNormalMode
        ) return BrowserAgentPermissionDecision.REQUIRE_CONFIRMATION
        return BrowserAgentPermissionDecision.ALLOW
    }
}
