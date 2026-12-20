package com.nova.browser.ai

import com.nova.browser.engine.TabMode
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

enum class BrowserAgentActionType(val requiresConfirmationInNormalMode: Boolean) {
    NAVIGATE(false), OPEN_TAB(false), CLOSE_TAB(true), SELECT_TAB(false), CLICK(true),
    TYPE_TEXT(true), SCROLL(false), GO_BACK(false), GO_FORWARD(false), RELOAD(false),
    EXTRACT_PAGE_TEXT(false), FIND_IN_PAGE(false), CLEAR_FIND_IN_PAGE(false), SEARCH_WEB(false),
    STOP_LOADING(false), SET_DESKTOP_MODE(true), SCROLL_TO_TOP(false), SCROLL_TO_BOTTOM(false), SCROLL_TO_ELEMENT(false),
    SET_BROWSER_SETTING(true), ADD_BOOKMARK(false), DOWNLOAD_FILE(true), SUBMIT_FORM(true)
}
enum class BrowserAgentTaskStatus { READY, NEEDS_CLARIFICATION, AWAITING_CONFIRMATION, COMPLETED, CANCELLED, FAILED }
enum class BrowserAgentTaskOrigin { USER }
enum class NormalBrowserAgentPermission { BALANCED, CONFIRM_EVERY_ACTION }
enum class BrowserAgentPermissionDecision { ALLOW, REQUIRE_CONFIRMATION, DENY }
enum class BrowserAgentGateStatus {
    NEEDS_CONFIRMATION, ACTION_EXECUTED, NEEDS_CLARIFICATION, COMPLETED, CANCELLED, FAILED,
    INVALID_APPROVAL, ACTION_IN_PROGRESS
}

/** Exact tab and engine object captured when the user starts a task. */
data class BrowserAgentContext(
    val mode: TabMode,
    val isActiveTab: Boolean,
    val isSameEngine: Boolean,
    val tabId: String? = null,
    val engineIdentity: Any? = null,
    val documentGeneration: Long = 0L,
    val supportsStopLoading: Boolean = false,
    val supportsDesktopMode: Boolean = false,
    val isOneVpnEnabled: Boolean = false
)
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
    val failureMessage: String? = null,
    val userInstruction: String = summary,
    val completedActions: List<BrowserAgentAction> = emptyList(),
    val replanCount: Int = 0,
    val requiresResumeObservation: Boolean = false,
    val researchSources: List<BrowserAgentResearchSource> = emptyList(),
    val normalPermission: NormalBrowserAgentPermission = NormalBrowserAgentPermission.BALANCED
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
