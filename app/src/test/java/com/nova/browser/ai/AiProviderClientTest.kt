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
}
