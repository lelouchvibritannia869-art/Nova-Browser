package com.nova.browser.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProviderCatalogTest {
    @Test
    fun exposesAllSevenConfiguredProvidersWithSecureEndpointsAndEditableDefaults() {
        assertEquals(
            setOf("CHATGPT", "CLAUDE", "PERPLEXITY", "GROK", "GEMINI", "DEEPSEEK", "KIMI"),
            AiProvider.values().map { it.name }.toSet()
        )
        AiProvider.values().forEach { provider ->
            assertTrue("${provider.label} endpoint must use HTTPS", provider.endpoint.startsWith("https://"))
            assertFalse("${provider.label} must have a default model", provider.defaultModel.isBlank())
        }
    }

    @Test
    fun providerProtocolsMatchTheirApiFamilies() {
        assertEquals(AiProvider.Protocol.OPENAI_COMPATIBLE, AiProvider.CHATGPT.protocol)
        assertEquals(AiProvider.Protocol.ANTHROPIC, AiProvider.CLAUDE.protocol)
        assertEquals(AiProvider.Protocol.OPENAI_COMPATIBLE, AiProvider.PERPLEXITY.protocol)
        assertEquals(AiProvider.Protocol.OPENAI_COMPATIBLE, AiProvider.GROK.protocol)
        assertEquals(AiProvider.Protocol.GEMINI, AiProvider.GEMINI.protocol)
        assertEquals(AiProvider.Protocol.OPENAI_COMPATIBLE, AiProvider.DEEPSEEK.protocol)
        assertEquals(AiProvider.Protocol.OPENAI_COMPATIBLE, AiProvider.KIMI.protocol)
    }
}
