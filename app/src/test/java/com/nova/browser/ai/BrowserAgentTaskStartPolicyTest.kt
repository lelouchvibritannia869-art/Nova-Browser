package com.nova.browser.ai

import com.nova.browser.engine.TabMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserAgentTaskStartPolicyTest {
    private fun context(active: Boolean = true, sameEngine: Boolean = true) = BrowserAgentContext(
        mode = TabMode.NORMAL,
        isActiveTab = active,
        isSameEngine = sameEngine,
        tabId = "tab-1",
        engineIdentity = Any()
    )

    @Test fun trimsInstructionAndPreservesOptionalPageContext() {
        val request = BrowserAgentTaskStartPolicy.validate("  Find this page  ", context(), "page text")
        assertEquals("Find this page", request.instruction)
        assertEquals("page text", request.pageContext)
    }

    @Test fun rejectsBlankAndOversizedInstructions() {
        assertThrows(IllegalArgumentException::class.java) {
            BrowserAgentTaskStartPolicy.validate("  ", context(), null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            BrowserAgentTaskStartPolicy.validate("x".repeat(BrowserAgentTaskStartPolicy.MAX_INSTRUCTION_LENGTH + 1), context(), null)
        }
    }

    @Test fun rejectsInactiveOrMismatchedEngineContexts() {
        assertThrows(IllegalArgumentException::class.java) {
            BrowserAgentTaskStartPolicy.validate("Search", context(active = false), null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            BrowserAgentTaskStartPolicy.validate("Search", context(sameEngine = false), null)
        }
    }

    @Test fun rejectsOversizedPageContext() {
        assertThrows(IllegalArgumentException::class.java) {
            BrowserAgentTaskStartPolicy.validate("Search", context(), "x".repeat(BrowserAgentTaskStartPolicy.MAX_PAGE_CONTEXT_LENGTH + 1))
        }
    }

    @Test fun freezesPlanListAndActionArguments() {
        val args = linkedMapOf("query" to "nova")
        val steps = mutableListOf(BrowserAgentAction(type = BrowserAgentActionType.SEARCH_WEB, description = "Search", arguments = args))
        val frozen = BrowserAgentTaskStartPolicy.freezeSteps(steps)
        args["query"] = "changed"
        steps.clear()
        assertEquals("nova", frozen.single().arguments["query"])
        assertThrows(UnsupportedOperationException::class.java) { (frozen as MutableList).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (frozen.single().arguments as MutableMap).put("x", "y") }
        assertTrue(frozen.isNotEmpty())
    }
}
