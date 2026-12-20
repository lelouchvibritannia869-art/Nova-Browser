package com.nova.browser.ai

import com.nova.browser.engine.TabMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class BrowserAgentActionRegistryTest {
    private fun signal() = BrowserAgentCancellationSignal(AtomicBoolean(false))

    @Test fun unregisteredActionsFailClosed() {
        val result = RegistryBrowserAgentControlApi(BrowserAgentActionRegistry()).execute(
            BrowserAgentAction(type = BrowserAgentActionType.NAVIGATE, description = "Navigate"),
            BrowserAgentContext(TabMode.NORMAL, true, true),
            signal()
        )
        assertFalse(result.succeeded)
        assertTrue(result.message.contains("not available"))
    }

    @Test fun registeredHandlerIsInvokedOnlyForItsActionType() {
        val registry = BrowserAgentActionRegistry()
        var calls = 0
        registry.register(BrowserAgentActionType.SCROLL) { _, _, cancellation ->
            assertFalse(cancellation.isCancelled())
            calls++
            BrowserAgentActionResult(true, "Scrolled")
        }
        val result = RegistryBrowserAgentControlApi(registry).execute(
            BrowserAgentAction(type = BrowserAgentActionType.SCROLL, description = "Scroll"),
            BrowserAgentContext(TabMode.NORMAL, true, true),
            signal()
        )
        assertTrue(result.succeeded)
        assertEquals(1, calls)
        assertEquals(setOf(BrowserAgentActionType.SCROLL), registry.registeredTypes())
    }

    @Test fun duplicateHandlerRegistrationIsRejected() {
        val registry = BrowserAgentActionRegistry()
        val handler = BrowserAgentActionHandler { _, _, _ -> BrowserAgentActionResult(true, "OK") }
        registry.register(BrowserAgentActionType.SCROLL, handler)
        assertThrows(IllegalArgumentException::class.java) {
            registry.register(BrowserAgentActionType.SCROLL, handler)
        }
    }
}
