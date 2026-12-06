package com.nova.browser.ai

import com.nova.browser.engine.TabMode
import org.junit.Assert.assertEquals
import org.junit.Test

class BrowserAgentPermissionPolicyTest {
    private val safeAction = BrowserAgentAction(type = BrowserAgentActionType.SCROLL, description = "Scroll")
    private val sensitiveAction = BrowserAgentAction(type = BrowserAgentActionType.SUBMIT_FORM, description = "Submit")

    @Test fun normalBalancedAllowsRoutineActions() {
        assertEquals(BrowserAgentPermissionDecision.ALLOW,
            BrowserAgentPermissionPolicy.decide(safeAction, context(TabMode.NORMAL)))
    }
    @Test fun normalBalancedRequiresConfirmationForSensitiveActions() {
        assertEquals(BrowserAgentPermissionDecision.REQUIRE_CONFIRMATION,
            BrowserAgentPermissionPolicy.decide(sensitiveAction, context(TabMode.NORMAL)))
    }
    @Test fun downloadsRequireConfirmationInNormalMode() {
        val download = BrowserAgentAction(
            type = BrowserAgentActionType.DOWNLOAD_FILE,
            description = "Download the requested file",
            arguments = mapOf("url" to "https://example.com/report.pdf")
        )
        assertEquals(BrowserAgentPermissionDecision.REQUIRE_CONFIRMATION,
            BrowserAgentPermissionPolicy.decide(download, context(TabMode.NORMAL)))
    }
    @Test fun normalModeCanRequireConfirmationForEveryAction() {
        assertEquals(BrowserAgentPermissionDecision.REQUIRE_CONFIRMATION,
            BrowserAgentPermissionPolicy.decide(
                safeAction, context(TabMode.NORMAL), NormalBrowserAgentPermission.CONFIRM_EVERY_ACTION
            ))
    }
    @Test fun privateAndGuestRequireConfirmationForEveryAction() {
        for (mode in listOf(TabMode.PRIVATE, TabMode.GUEST)) {
            for (action in BrowserAgentActionType.values()) {
                assertEquals("$mode must confirm $action", BrowserAgentPermissionDecision.REQUIRE_CONFIRMATION,
                    BrowserAgentPermissionPolicy.decide(
                        BrowserAgentAction(type = action, description = "Test action"), context(mode)
                    ))
            }
        }
    }
    @Test fun inactiveOrDifferentEngineContextIsDenied() {
        assertEquals(BrowserAgentPermissionDecision.DENY,
            BrowserAgentPermissionPolicy.decide(safeAction, BrowserAgentContext(TabMode.NORMAL, false, true)))
        assertEquals(BrowserAgentPermissionDecision.DENY,
            BrowserAgentPermissionPolicy.decide(safeAction, BrowserAgentContext(TabMode.NORMAL, true, false)))
    }
    private fun context(mode: TabMode) = BrowserAgentContext(mode, true, true)
}
