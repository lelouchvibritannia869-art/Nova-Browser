package com.nova.browser.ai
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
class AiProviderModelDiscoveryTest {
 @Test fun parsesOpenAiCatalog() = assertEquals(listOf("gpt-test"), AiProviderModelDiscovery.parse(AiProvider.CHATGPT, """{"data":[{"id":"gpt-test"},{"id":"whisper-test"},{"id":"bad model"}]}"""))
 @Test fun parsesClaudeCatalog() = assertEquals(listOf("claude-test"), AiProviderModelDiscovery.parse(AiProvider.CLAUDE, """{"data":[{"id":"claude-test"}]}"""))
 @Test fun filtersGeminiEmbeddingModels() = assertEquals(listOf("gemini-test"), AiProviderModelDiscovery.parse(AiProvider.GEMINI, """{"models":[{"name":"models/gemini-test","supportedGenerationMethods":["generateContent"]},{"name":"models/text-embedding-004","supportedGenerationMethods":["embedContent"]}]}"""))
 @Test fun rejectsEmptyCatalog() { assertTrue(runCatching { AiProviderModelDiscovery.parse(AiProvider.CHATGPT, """{"data":[]}""") }.exceptionOrNull() is IllegalArgumentException) }
}
