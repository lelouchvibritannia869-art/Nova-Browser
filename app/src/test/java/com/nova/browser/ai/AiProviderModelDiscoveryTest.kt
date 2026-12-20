package com.nova.browser.ai
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
class AiProviderModelDiscoveryTest {
 @Test fun parsesOpenAiCatalog() = assertEquals(listOf("gpt-test"), AiProviderModelDiscovery.parse(AiProvider.CHATGPT, """{"data":[{"id":"gpt-test"},{"id":"whisper-test"},{"id":"bad model"}]}"""))
 @Test fun parsesClaudeCatalog() = assertEquals(listOf("claude-test"), AiProviderModelDiscovery.parse(AiProvider.CLAUDE, """{"data":[{"id":"claude-test"}]}"""))
 @Test fun filtersGeminiEmbeddingModels() = assertEquals(listOf("gemini-test"), AiProviderModelDiscovery.parse(AiProvider.GEMINI, """{"models":[{"name":"models/gemini-test","supportedGenerationMethods":["generateContent"]},{"name":"models/text-embedding-004","supportedGenerationMethods":["embedContent"]}]}"""))
 @Test fun parsesOpenAiCompatibleCatalogsForEverySupportedProvider() {
  val body = """{"data":[{"id":"chat-model"},{"id":"embedding-model"}]}"""
  listOf(AiProvider.CHATGPT, AiProvider.PERPLEXITY, AiProvider.GROK, AiProvider.DEEPSEEK, AiProvider.KIMI).forEach { provider ->
   assertEquals(listOf("chat-model"), AiProviderModelDiscovery.parse(provider, body))
  }
 }
 @Test fun rejectsEmptyCatalog() { assertTrue(runCatching { AiProviderModelDiscovery.parse(AiProvider.CHATGPT, """{"data":[]}""") }.exceptionOrNull() is IllegalArgumentException) }
 @Test fun deduplicatesCatalogIdsAndIgnoresNonTextModels() {
  val body = """{"data":[{"id":"gpt-4.1"},{"id":"gpt-4.1"},{"id":"whisper-1"},{"id":"bad model"}]}"""
  assertEquals(listOf("gpt-4.1"), AiProviderModelDiscovery.parse(AiProvider.CHATGPT, body))
 }
 @Test fun rejectsOversizedCatalogWithoutReadingItAll() {
  val reader = java.io.StringReader("x".repeat(200_001))
  assertTrue(runCatching { AiProviderModelDiscovery.readBounded(reader) }.exceptionOrNull() is IllegalArgumentException)
 }
}
