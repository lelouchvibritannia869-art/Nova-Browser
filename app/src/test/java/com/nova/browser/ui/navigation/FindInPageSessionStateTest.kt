package com.nova.browser.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FindInPageSessionStateTest {
    @Test
    fun acceptsOnlyTheCurrentPageEngineAndTab() {
        var generation = 7L
        var currentEngine = true
        var activeTab = true
        val guard = FindInPageSessionGuard({ generation }, { currentEngine }, { activeTab })

        assertTrue(guard.isCurrent(7L))
        generation = 8L
        assertFalse(guard.isCurrent(7L))
        generation = 7L
        currentEngine = false
        assertFalse(guard.isCurrent(7L))
        currentEngine = true
        activeTab = false
        assertFalse(guard.isCurrent(7L))
    }

    @Test
    fun dismissingAnOlderDialogCannotClearTheNewerCallback() {
        val registry = FindInPageInvalidationRegistry()
        var oldCalls = 0
        var newCalls = 0
        val oldCallback: () -> Unit = { oldCalls++ }
        val newCallback: () -> Unit = { newCalls++ }

        registry.register(oldCallback)
        registry.register(newCallback)
        registry.clearIfCurrent(oldCallback)
        registry.invalidate()

        assertEquals(0, oldCalls)
        assertEquals(1, newCalls)

        registry.clearIfCurrent(newCallback)
        registry.invalidate()
        assertEquals(1, newCalls)
    }
}
