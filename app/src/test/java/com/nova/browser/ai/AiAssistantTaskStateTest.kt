package com.nova.browser.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AiAssistantTaskStateTest {
    @Test fun failedTurnIsStoredAsOneSnapshotAndCopiesHistory() {
        val state = AiAssistantTaskState()
        val history = mutableListOf(AiMessage("user", "question"))

        state.rememberFailedTurn("question", AiProvider.CHATGPT, "gpt-4.1-mini", history)
        history.clear()

        val failed = state.failedTurn
        assertEquals("question", failed?.prompt)
        assertEquals(AiProvider.CHATGPT, failed?.provider)
        assertEquals("gpt-4.1-mini", failed?.model)
        assertEquals(1, failed?.history?.size)
    }

    @Test fun clearingFailedTurnRemovesTheEntireRetrySnapshot() {
        val state = AiAssistantTaskState()
        state.rememberFailedTurn("question", AiProvider.CLAUDE, "claude-sonnet-4-5", emptyList())
        state.clearFailedTurn()
        assertNull(state.failedTurn)
    }
}
