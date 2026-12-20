package com.nova.browser.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BrowserAgentPlanParserTest {
    @Test fun parsesAllowListedActionsAndSimpleArguments() {
        val plan = BrowserAgentPlanParser.parse(
            """{"summary":"Open a site","steps":[{"action":"NAVIGATE","description":"Open the requested site","arguments":{"url":"https://example.com"}}]}"""
        )
        assertEquals("Open a site", plan.summary)
        assertEquals(BrowserAgentActionType.NAVIGATE, plan.steps.single().type)
        assertEquals("https://example.com", plan.steps.single().arguments["url"])
    }
    @Test fun acceptsOnlySimpleHttpDownloadArguments() {
        val plan = BrowserAgentPlanParser.parse(
            """{"summary":"Download a report","steps":[{"action":"DOWNLOAD_FILE","description":"Download the report","arguments":{"url":"https://example.com/report.pdf","title":"Report"}}]}"""
        )
        assertEquals(BrowserAgentActionType.DOWNLOAD_FILE, plan.steps.single().type)
        assertEquals("https://example.com/report.pdf", plan.steps.single().arguments["url"])
    }
    @Test fun parsesNewSafeEngineActions() {
        val scrollPlan = BrowserAgentPlanParser.parse(
            """{"summary":"Move to top","steps":[{"action":"SCROLL_TO_TOP","description":"Move to top"}]}"""
        )
        val desktopPlan = BrowserAgentPlanParser.parse(
            """{"summary":"Use desktop layout","steps":[{"action":"SET_DESKTOP_MODE","description":"Use desktop layout","arguments":{"enabled":"true"}}]}"""
        )
        val stopPlan = BrowserAgentPlanParser.parse(
            """{"summary":"Stop loading","steps":[{"action":"STOP_LOADING","description":"Stop loading"}]}"""
        )
        assertEquals(BrowserAgentActionType.SCROLL_TO_TOP, scrollPlan.steps.single().type)
        assertEquals(BrowserAgentActionType.SET_DESKTOP_MODE, desktopPlan.steps.single().type)
        assertEquals("true", desktopPlan.steps.single().arguments["enabled"])
        assertEquals(BrowserAgentActionType.STOP_LOADING, stopPlan.steps.single().type)
    }

    @Test fun parsesScrollToElementWithOneTarget() {
        val plan = BrowserAgentPlanParser.parse(
            """{"summary":"Find pricing","steps":[{"action":"SCROLL_TO_ELEMENT","description":"Move to pricing","arguments":{"targetText":"Pricing"}}]}"""
        )
        assertEquals(BrowserAgentActionType.SCROLL_TO_ELEMENT, plan.steps.single().type)
        assertEquals("Pricing", plan.steps.single().arguments["targetText"])
    }

    @Test fun desktopModeChangeMustBeTerminal() {
        val invalid = """{"summary":"Switch then scroll","steps":[{"action":"SET_DESKTOP_MODE","description":"Desktop","arguments":{"enabled":"true"}},{"action":"SCROLL","description":"Scroll"}]}"""
        assertThrows(IllegalArgumentException::class.java) { BrowserAgentPlanParser.parse(invalid) }
    }

    @Test fun engineActionsThatChangeTheDocumentMustBeTerminal() {
        val invalid = """{"summary":"Stop then continue","steps":[{"action":"STOP_LOADING","description":"Stop"},{"action":"SCROLL","description":"Scroll"}]}"""
        assertThrows(IllegalArgumentException::class.java) { BrowserAgentPlanParser.parse(invalid) }
    }

    @Test fun acceptsClarificationWithoutExecutableSteps() {
        val plan = BrowserAgentPlanParser.parse(
            """{"summary":"Which site?","clarification":"Tell me the website","steps":[]}"""
        )
        assertEquals("Tell me the website", plan.clarification)
        assertEquals(0, plan.steps.size)
    }
    @Test fun acceptsExplicitCompletedResponseOnlyDuringReplanning() {
        val completed = """{"summary":"The goal is already achieved","completed":true,"steps":[]}"""
        assertThrows(IllegalArgumentException::class.java) { BrowserAgentPlanParser.parse(completed) }
        val plan = BrowserAgentPlanParser.parse(completed, allowCompleted = true)
        assertEquals("The goal is already achieved", plan.summary)
        assertEquals(0, plan.steps.size)
    }

    @Test fun completedResponseCannotContainMoreActions() {
        val invalid = """{"summary":"Done","completed":true,"steps":[{"action":"RELOAD","description":"Reload"}]}"""
        assertThrows(IllegalArgumentException::class.java) { BrowserAgentPlanParser.parse(invalid, allowCompleted = true) }
    }

    @Test fun rejectsUnknownActionNames() {
        assertThrows(IllegalArgumentException::class.java) {
            BrowserAgentPlanParser.parse(
                """{"summary":"Unsafe","steps":[{"action":"RUN_SHELL","description":"Run a command","arguments":{}}]}"""
            )
        }
    }
    @Test fun rejectsPlansOverTheStepLimit() {
        val steps = (0..BrowserAgentPlanParser.MAX_STEPS).joinToString(",") {
            """{"action":"SCROLL","description":"Scroll","arguments":{}}"""
        }
        assertThrows(IllegalArgumentException::class.java) {
            BrowserAgentPlanParser.parse("""{"summary":"Too many","steps":[$steps]}""")
        }
    }
    @Test fun acceptsTwentyActionPlans() {
        val steps = (1..BrowserAgentPlanParser.MAX_STEPS).joinToString(",") {
            """{"action":"SCROLL","description":"Scroll","arguments":{}}"""
        }
        assertEquals(20, BrowserAgentPlanParser.parse("""{"summary":"Long task","steps":[$steps]}""").steps.size)
    }
    @Test fun rejectsNestedArgumentValues() {
        assertThrows(IllegalArgumentException::class.java) {
            BrowserAgentPlanParser.parse(
                """{"summary":"Invalid","steps":[{"action":"NAVIGATE","description":"Navigate","arguments":{"url":{"nested":"value"}}}]}"""
            )
        }
    }
    @Test fun rejectsArrayArgumentsContainer() {
        assertThrows(IllegalArgumentException::class.java) {
            BrowserAgentPlanParser.parse(
                """{"summary":"Invalid","steps":[{"action":"NAVIGATE","description":"Navigate","arguments":["unexpected"]}]}"""
            )
        }
    }
    @Test fun rejectsScalarArgumentsContainer() {
        assertThrows(IllegalArgumentException::class.java) {
            BrowserAgentPlanParser.parse(
                """{"summary":"Invalid","steps":[{"action":"NAVIGATE","description":"Navigate","arguments":"unexpected"}]}"""
            )
        }
    }
    @Test fun defaultsMissingArgumentsToEmptyObject() {
        val plan = BrowserAgentPlanParser.parse(
            """{"summary":"Open a site","steps":[{"action":"RELOAD","description":"Reload page"}]}"""
        )
        assertEquals(emptyMap<String, String>(), plan.steps.single().arguments)
    }
    @Test fun tabSelectionAndDownloadsMustBeTerminalActions() {
        val invalid = """{"summary":"Switch then continue","steps":[{"action":"SELECT_TAB","description":"Select tab","arguments":{"url":"https://example.com"}},{"action":"RELOAD","description":"Reload","arguments":{}}]}"""
        assertThrows(IllegalArgumentException::class.java) { BrowserAgentPlanParser.parse(invalid) }
    }
}
