package com.nova.browser.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserAgentConfirmationFormatterTest {
    @Test fun formatsActionAndSortsArguments() {
        val action = BrowserAgentAction(
            type = BrowserAgentActionType.TYPE_TEXT,
            description = "Enter search text",
            arguments = mapOf("z" to "last", "a" to "first")
        )

        val formatted = BrowserAgentConfirmationFormatter.format(action, "https://example.com")

        assertTrue(formatted.startsWith("Current page: https://example.com\nAction: TYPE_TEXT\nEnter search text"))
        assertTrue(formatted.indexOf("a: first") < formatted.indexOf("z: last"))
    }

    @Test fun limitsUntrustedDisplayFields() {
        val action = BrowserAgentAction(
            type = BrowserAgentActionType.NAVIGATE,
            description = "d".repeat(600),
            arguments = mapOf("url" to "u".repeat(2_100))
        )

        val formatted = BrowserAgentConfirmationFormatter.format(action, "p".repeat(1_300))

        assertEquals(1_200, formatted.substringAfter("Current page: ").substringBefore("\n").length)
        assertEquals(500, formatted.substringAfter("Action: NAVIGATE\n").substringBefore("\nurl:").length)
        assertTrue(formatted.endsWith("u".repeat(2_000)))
    }

    @Test fun addsWarningsForActionsWithExternalSideEffects() {
        val click = BrowserAgentAction(type = BrowserAgentActionType.CLICK, description = "Click submit")
        val submit = BrowserAgentAction(type = BrowserAgentActionType.SUBMIT_FORM, description = "Send form")
        val download = BrowserAgentAction(type = BrowserAgentActionType.DOWNLOAD_FILE, description = "Download file")

        assertTrue(BrowserAgentConfirmationFormatter.format(click, "").contains("may run website code"))
        assertTrue(BrowserAgentConfirmationFormatter.format(submit, "").contains("sends its entered values"))
        assertTrue(BrowserAgentConfirmationFormatter.format(download, "").contains("direct GET request"))
    }
}
