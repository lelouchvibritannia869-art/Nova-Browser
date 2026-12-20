package com.nova.browser.ai

import org.json.JSONArray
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

    @Test
    fun twentyActionResearchResponseParsesWithExpandedPlanningRequestBudget() {
        val messages = listOf(AiMessage("user", "Compare four requested sources"))
        val request = AiProviderClient.buildPayload(
            AiProvider.CHATGPT, "test-model", "system", messages,
            AiProviderClient.MAX_OUTPUT_TOKENS
        )
        assertEquals(8_192, request.getInt("max_tokens"))

        val steps = JSONArray()
        for (source in 1..4) {
            steps.put(JSONObject().put("action", "NAVIGATE")
                .put("description", "Open requested research source $source and load its report page")
                .put("arguments", JSONObject().put("url", "https://research.example.com/reports/2026/source-$source?view=full")))
            steps.put(JSONObject().put("action", "EXTRACT_PAGE_TEXT")
                .put("description", "Capture the visible report text from source $source")
                .put("arguments", JSONObject()))
            steps.put(JSONObject().put("action", "SCROLL")
                .put("description", "Scroll through source $source to inspect the next section")
                .put("arguments", JSONObject().put("direction", "down").put("pixels", 850)))
            steps.put(JSONObject().put("action", "EXTRACT_PAGE_TEXT")
                .put("description", "Capture the remaining visible section from source $source")
                .put("arguments", JSONObject()))
            steps.put(JSONObject().put("action", "SCROLL")
                .put("description", "Return to the top of source $source before continuing")
                .put("arguments", JSONObject().put("direction", "up").put("pixels", 650)))
        }
        val response = JSONObject().put("summary", "Compare four requested research sources")
            .put("steps", steps).toString()
        val plan = BrowserAgentPlanParser.parse(response)
        assertEquals(20, plan.steps.size)
        assertEquals(BrowserAgentActionType.NAVIGATE, plan.steps.first().type)
        assertEquals(BrowserAgentActionType.SCROLL, plan.steps.last().type)
    }

    @Test
    fun providerResponseIsBoundedWhileReading() {
        assertEquals("small response", AiProviderClient.readBounded(java.io.StringReader("small response")))
        val oversized = runCatching {
            AiProviderClient.readBounded(java.io.StringReader("x".repeat(100_001)))
        }.exceptionOrNull()
        assertTrue(oversized is AiProviderException)
        assertEquals(AiFailureKind.INVALID_RESPONSE, (oversized as AiProviderException).kind)
    }

    @Test
    fun completionParserCombinesAllTextBlocksForSupportedProtocols() {
        val cancellation = AiRequestCancellation()
        val anthropic = AiProviderClient.parseCompletionResult(
            AiProvider.CLAUDE,
            """{"content":[{"type":"thinking","thinking":"hidden"},{"type":"text","text":"First"},{"type":"text","text":"Second"}]}""",
            cancellation
        )
        assertEquals("First\nSecond", anthropic.answer)

        val gemini = AiProviderClient.parseCompletionResult(
            AiProvider.GEMINI,
            """{"candidates":[{"content":{"parts":[{"text":"Alpha"},{"inlineData":{"data":"ignored"}},{"text":"Beta"}]}}]}""",
            cancellation
        )
        assertEquals("Alpha\nBeta", gemini.answer)

        val openAi = AiProviderClient.parseCompletionResult(
            AiProvider.CHATGPT,
            """{"choices":[{"message":{"content":[{"type":"text","text":"One"},{"type":"image","image_url":{}},{"type":"text","text":"Two"}]}}]}""",
            cancellation
        )
        assertEquals("One\nTwo", openAi.answer)
    }
}
