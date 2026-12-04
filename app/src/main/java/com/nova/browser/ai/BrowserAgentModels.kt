package com.nova.browser.ai

import com.nova.browser.engine.TabMode
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Actions the planner may describe. Concrete engine handlers are registered by later integration phases. */
enum class BrowserAgentActionType(val requiresConfirmationInNormalMode: Boolean) {
    NAVIGATE(false), OPEN_TAB(false), CLOSE_TAB(true), SELECT_TAB(false), CLICK(false),
    TYPE_TEXT(true), SCROLL(false), GO_BACK(false), GO_FORWARD(false), RELOAD(false),
    EXTRACT_PAGE_TEXT(false), SEARCH_WEB(false), SET_BROWSER_SETTING(true), ADD_BOOKMARK(false),
    DOWNLOAD_FILE(true), SUBMIT_FORM(true)
}
enum class BrowserAgentTaskStatus { READY, NEEDS_CLARIFICATION, AWAITING_CONFIRMATION, COMPLETED, CANCELLED, FAILED }
enum class BrowserAgentTaskOrigin { USER }
enum class NormalBrowserAgentPermission { BALANCED, CONFIRM_EVERY_ACTION }
enum class BrowserAgentPermissionDecision { ALLOW, REQUIRE_CONFIRMATION, DENY }
enum class BrowserAgentGateStatus {
    NEEDS_CONFIRMATION, ACTION_EXECUTED, NEEDS_CLARIFICATION, COMPLETED, CANCELLED, FAILED, INVALID_APPROVAL
}

data class BrowserAgentContext(val mode: TabMode, val isActiveTab: Boolean, val isSameEngine: Boolean)

/** Cooperative cancellation signal passed to each action handler. Handlers must check it during long work. */
class BrowserAgentCancellationSignal internal constructor(private val cancelled: AtomicBoolean) {
    fun isCancelled(): Boolean = cancelled.get()
}

data class BrowserAgentAction(
    val id: String = UUID.randomUUID().toString(),
    val type: BrowserAgentActionType,
    val description: String,
    val arguments: Map<String, String> = emptyMap()
)
data class BrowserAgentPlan(val summary: String, val steps: List<BrowserAgentAction>, val clarification: String? = null)
data class BrowserAgentTask(
    val id: String = UUID.randomUUID().toString(),
    val origin: BrowserAgentTaskOrigin = BrowserAgentTaskOrigin.USER,
    val summary: String,
    val steps: List<BrowserAgentAction>,
    val status: BrowserAgentTaskStatus,
    val nextStepIndex: Int = 0,
    val failureMessage: String? = null
) {
    val currentAction: BrowserAgentAction? get() = steps.getOrNull(nextStepIndex)
}
data class BrowserAgentActionResult(
    val succeeded: Boolean,
    val message: String,
    val details: Map<String, String> = emptyMap()
)
data class BrowserAgentStepGate(
    val status: BrowserAgentGateStatus,
    val task: BrowserAgentTask?,
    val action: BrowserAgentAction? = null,
    val confirmationToken: String? = null,
    val result: BrowserAgentActionResult? = null,
    val message: String? = null
)
