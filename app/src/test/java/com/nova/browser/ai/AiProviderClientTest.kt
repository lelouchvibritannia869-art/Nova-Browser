package com.nova.browser.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProviderClientTest {
    @Test
    fun pageContextUsesSeparateBoundedMessageAndPreservesTrailingFieldLabels() {
        val context = "x".repeat(11_940) + "\nVisible editable fields:\nEmail (email)"
        val userMessage = AiMessage("user", "Plan a search")
        val prepared = AiProviderClient.buildRequestHistory(listOf(userMessage), context)

        assertEquals(2, prepared.size)
        assertTrue(prepared[0].content.startsWith(AiProviderClient.PAGE_CONTEXT_PREFIX))
        assertEquals("Plan a search", prepared[1].content)
        val serialized = AiProviderClient.serializedContent(prepared[0])
        assertTrue(serialized.contains("Email (email)"))
        assertTrue(serialized.contains("\\nVisible editable fields"))
        assertTrue(serialized.endsWith("}"))
        assertEquals(
            AiProviderClient.PAGE_CONTEXT_PREFIX.length + JSONObject().put("content", context).toString().length,
            serialized.length
        )
    }
    @Test
    fun agentPlanOutputBudgetIsAppliedToEveryProviderProtocol() {
        val messages = listOf(AiMessage("user", "Create a 20-action plan"))
        val budget = AiProviderClient.MAX_OUTPUT_TOKENS

        val openAi = AiProviderClient.buildPayload(AiProvider.CHATGPT, "test-model", "system", messages, budget)
        assertEquals(budget, openAi.getInt("max_tokens"))

        val anthropic = AiProviderClient.buildPayload(AiProvider.CLAUDE, "test-model", "system", messages, budget)
        assertEquals(budget, anthropic.getInt("max_tokens"))

        val gemini = AiProviderClient.buildPayload(AiProvider.GEMINI, "test-model", "system", messages, budget)
        assertEquals(budget, gemini.getJSONObject("generationConfig").getInt("maxOutputTokens"))
    }

    @Test
    fun normalAssistantOutputBudgetRemainsAtExistingDefault() {
        val messages = listOf(AiMessage("user", "Hello"))
        val payload = AiProviderClient.buildPayload(AiProvider.CHATGPT, "test-model", "system", messages)
        assertEquals(1_400, payload.getInt("max_tokens"))
    }

    @Test
    fun rejectsUnboundedProviderOutputBudgets() {
        val messages = listOf(AiMessage("user", "Create a plan"))
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            AiProviderClient.buildPayload(AiProvider.CHATGPT, "test-model", "system", messages, 8_193)
        }
    }

}
