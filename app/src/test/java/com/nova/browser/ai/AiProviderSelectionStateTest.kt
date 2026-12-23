package com.nova.browser.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProviderSelectionStateTest {
    @Test
    fun startsInAutomaticModeWithConfiguredProvider() {
        val state = AiProviderSelectionState(AiProvider.CHATGPT)
        assertEquals(AiProvider.CHATGPT, state.selectedProvider)
        assertTrue(state.autoModel)
    }

    @Test
    fun selectingProviderUsesManualModelMode() {
        val state = AiProviderSelectionState(AiProvider.CHATGPT)
        state.select(AiProvider.CLAUDE)
        assertEquals(AiProvider.CLAUDE, state.selectedProvider)
        assertFalse(state.autoModel)
    }

    @Test
    fun returningToAutomaticModeUsesConfiguredProvider() {
        val state = AiProviderSelectionState(AiProvider.CHATGPT)
        state.select(AiProvider.CLAUDE)
        state.useAutomatic(AiProvider.GEMINI)
        assertEquals(AiProvider.GEMINI, state.selectedProvider)
        assertTrue(state.autoModel)
    }
}
