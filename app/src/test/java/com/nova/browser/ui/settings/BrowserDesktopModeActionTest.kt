package com.nova.browser.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BrowserDesktopModeActionTest {
    private class RecordingEngine {
        val calls = mutableListOf<Boolean>()
        fun setDesktopMode(enabled: Boolean) { calls += enabled }
    }

    @Test
    fun appliesToggleToTheEngineThatIsCurrentAtClickTime() {
        var storedMode = false
        val firstEngine = RecordingEngine()
        var currentEngine = firstEngine
        val action = BrowserDesktopModeAction(
            updateStoredMode = { storedMode = it },
            applyToCurrentEngine = { currentEngine.setDesktopMode(it) }
        )

        action.setEnabled(true)
        val replacementEngine = RecordingEngine()
        currentEngine = replacementEngine
        action.setEnabled(false)

        assertEquals(listOf(true), firstEngine.calls)
        assertEquals(listOf(false), replacementEngine.calls)
        assertFalse(storedMode)
    }
}
