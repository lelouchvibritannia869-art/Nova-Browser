package com.nova.browser.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserAgentRequestIntentTest {
    @Test fun ordinaryAssistantPromptsNeverStartBrowserActions() {
        assertFalse(BrowserAgentRequestIntent.isExplicit("Open this page"))
        assertFalse(BrowserAgentRequestIntent.isExplicit("Can you read this page?"))
        assertFalse(BrowserAgentRequestIntent.isExplicit("Find the meaning of this word"))
    }

    @Test fun dedicatedPrefixesExplicitlyStartBrowserActions() {
        assertTrue(BrowserAgentRequestIntent.isExplicit("/agent open https://example.com"))
        assertTrue(BrowserAgentRequestIntent.isExplicit("browser: click Continue"))
        assertEquals("open https://example.com", BrowserAgentRequestIntent.instruction("/agent open https://example.com"))
        assertEquals("click Continue", BrowserAgentRequestIntent.instruction("browser: click Continue"))
    }
}
