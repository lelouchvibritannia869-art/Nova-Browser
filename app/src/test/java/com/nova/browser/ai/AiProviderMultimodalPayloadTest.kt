package com.nova.browser.ai
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
class AiProviderMultimodalPayloadTest {
 private val image = AiAttachment("image/jpeg", "YWJj", "image.jpg")
 @Test fun openAiUsesDataUrl() { val p=AiProviderClient.buildPayload(AiProvider.CHATGPT,"gpt","system",listOf(AiMessage("user","Look",attachments=listOf(image)))); assertTrue(p.getJSONArray("messages").getJSONObject(1).getJSONArray("content").getJSONObject(1).getJSONObject("image_url").getString("url").startsWith("data:image/jpeg;base64,")) }
 @Test fun claudeUsesBase64ImageBlock() { val p=AiProviderClient.buildPayload(AiProvider.CLAUDE,"claude","system",listOf(AiMessage("user","Look",attachments=listOf(image)))); assertEquals("base64",p.getJSONArray("messages").getJSONObject(0).getJSONArray("content").getJSONObject(1).getJSONObject("source").getString("type")) }
 @Test fun geminiUsesInlineData() { val p=AiProviderClient.buildPayload(AiProvider.GEMINI,"gemini","system",listOf(AiMessage("user","Look",attachments=listOf(image)))); assertEquals("image/jpeg",p.getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(1).getJSONObject("inline_data").getString("mime_type")) }
 @Test fun rejectsCombinedAttachmentsOverRequestBudget() {
  val large = "a".repeat(5 * 1024 * 1024)
  val messages = listOf(AiMessage("user", "Look", attachments = listOf(
   AiAttachment("image/jpeg", large, "one.jpg"), AiAttachment("image/jpeg", large, "two.jpg"), AiAttachment("image/jpeg", large, "three.jpg"))))
  assertTrue(runCatching { AiProviderClient.buildPayload(AiProvider.CHATGPT, "gpt", "system", messages) }.exceptionOrNull() is IllegalArgumentException)
 }
 @Test fun rejectsUnsupportedMimeTypesAndMoreThanEightImagesPerMessage() {
  val pdfLike = AiAttachment("application/pdf", "YWJj", "document.pdf")
  assertTrue(runCatching { AiProviderClient.buildPayload(AiProvider.CHATGPT, "gpt", "system", listOf(AiMessage("user", "Read", attachments = listOf(pdfLike)))) }.exceptionOrNull() is IllegalArgumentException)
  val tooMany = List(9) { image }
  assertTrue(runCatching { AiProviderClient.buildPayload(AiProvider.CHATGPT, "gpt", "system", listOf(AiMessage("user", "Look", attachments = tooMany))) }.exceptionOrNull() is IllegalArgumentException)
 }
 @Test fun rejectsSingleImageAboveSixMegabyteEncodedLimit() {
  val oversized = AiAttachment("image/jpeg", "a".repeat(6 * 1024 * 1024 + 1), "large.jpg")
  assertTrue(runCatching { AiProviderClient.buildPayload(AiProvider.CHATGPT, "gpt", "system", listOf(AiMessage("user", "Look", attachments = listOf(oversized)))) }.exceptionOrNull() is IllegalArgumentException)
 }
 @Test fun onlySupportedProvidersAcceptImages() { assertTrue(AiProviderClient.supportsImageInput(AiProvider.CHATGPT)); assertTrue(AiProviderClient.supportsImageInput(AiProvider.CLAUDE)); assertTrue(AiProviderClient.supportsImageInput(AiProvider.GEMINI)); assertFalse(AiProviderClient.supportsImageInput(AiProvider.PERPLEXITY)) }
}
