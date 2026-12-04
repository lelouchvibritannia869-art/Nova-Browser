package com.nova.browser.ai

import com.nova.browser.engine.TabMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserAgentActionRegistryTest {
    @Test fun unregisteredActionsFailClosed() {
        val api = RegistryBrowserAgentControlApi(BrowserAgentActionRegistry())
        val result = api.execute(
            BrowserAgentAction(type = BrowserAgentActionType.NAVIGATE, description = "Navigate"),
            BrowserAgentContext(TabMode.NORMAL, true, true)
        )
        assertFalse(result.succeeded)
        assertTrue(result.message.contains("not available"))
    }
    @Test fun registeredHandlerIsInvokedOnlyForItsActionType() {
        val registry = BrowserAgentActionRegistry()
        var calls = 0
        registry.register(BrowserAgentActionType.SCROLL) { _, _ ->
            calls++
            BrowserAgentActionResult(true, "Scrolled")
        }
        val result = RegistryBrowserAgentControlApi(registry).execute(
            BrowserAgentAction(type = BrowserAgentActionType.SCROLL, description = "Scroll"),
            BrowserAgentContext(TabMode.NORMAL, true, true)
        )
        assertTrue(result.succeeded)
        assertEquals(1, calls)
        assertEquals(setOf(BrowserAgentActionType.SCROLL), registry.registeredTypes())
    }
    @Test fun duplicateHandlerRegistrationIsRejected() {
        val registry = BrowserAgentActionRegistry()
        val handler = BrowserAgentActionHandler { _, _ -> BrowserAgentActionResult(true, "OK") }
        registry.register(BrowserAgentActionType.SCROLL, handler)
        assertThrows(IllegalArgumentException::class.java) {
            registry.register(BrowserAgentActionType.SCROLL, handler)
        }
    }
}
