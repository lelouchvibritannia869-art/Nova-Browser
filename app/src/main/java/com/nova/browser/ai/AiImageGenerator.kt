package com.nova.browser.ai

import android.util.Base64
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** OpenAI image generation. Uses only the locally stored ChatGPT key and never stores prompts. */
object AiImageGenerator {
    const val ENDPOINT = "https://api.openai.com/v1/images/generations"
    const val MODEL = "gpt-image-1"
    const val MAX_IMAGE_BYTES = 15 * 1024 * 1024

    fun generate(apiKey: CharArray, prompt: String, cancellation: AiRequestCancellation = AiRequestCancellation()): ByteArray {
        require(prompt.isNotBlank()) { "Describe the image first" }
        require(prompt.length <= 4_000) { "Image prompt is too long" }
        val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection)
        cancellation.attach(connection)
        try {
            cancellation.throwIfCancelled()
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 120_000
            connection.doOutput = true
            connection.setRequestProperty("Authorization", "Bearer ${String(apiKey)}")
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val payload = JSONObject().put("model", MODEL).put("prompt", prompt.trim())
                .put("size", "1024x1024").put("quality", "medium").put("n", 1)
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            cancellation.throwIfCancelled()
            val status = connection.responseCode
            cancellation.throwIfCancelled()
            val body = (if (status in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText().take(24 * 1024 * 1024) }.orEmpty()
            if (status !in 200..299) throw IOException("OpenAI image generation returned HTTP $status: ${body.take(500)}")
            val encoded = JSONObject(body).optJSONArray("data")?.optJSONObject(0)?.optString("b64_json")
                ?.takeIf { it.isNotBlank() } ?: throw IOException("OpenAI did not return an image")
            cancellation.throwIfCancelled()
            val bytes = Base64.decode(encoded, Base64.DEFAULT)
            if (bytes.isEmpty() || bytes.size > MAX_IMAGE_BYTES) throw IOException("Generated image is empty or larger than 15 MB")
            return bytes
        } finally {
            cancellation.detach(connection)
            connection.disconnect()
        }
    }
}
