package com.nova.browser.ai

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

enum class AiProvider(
    val label: String,
    val defaultModel: String,
    val endpoint: String,
    val protocol: Protocol
) {
    CHATGPT("ChatGPT", "gpt-4.1-mini", "https://api.openai.com/v1/chat/completions", Protocol.OPENAI_COMPATIBLE),
    CLAUDE("Claude", "claude-sonnet-4-5", "https://api.anthropic.com/v1/messages", Protocol.ANTHROPIC),
    PERPLEXITY("Perplexity", "sonar", "https://api.perplexity.ai/chat/completions", Protocol.OPENAI_COMPATIBLE),
    GROK("Grok", "grok-3-mini", "https://api.x.ai/v1/chat/completions", Protocol.OPENAI_COMPATIBLE),
    GEMINI("Gemini", "gemini-2.5-flash", "https://generativelanguage.googleapis.com/v1beta/models/", Protocol.GEMINI),
    DEEPSEEK("DeepSeek", "deepseek-chat", "https://api.deepseek.com/chat/completions", Protocol.OPENAI_COMPATIBLE),
    KIMI("Kimi", "kimi-k2-turbo-preview", "https://api.moonshot.ai/v1/chat/completions", Protocol.OPENAI_COMPATIBLE);

    enum class Protocol { OPENAI_COMPATIBLE, ANTHROPIC, GEMINI }
}

/** Provider/model preferences are non-secret, but must be consistent across the Normal and Gecko processes. */
class AiProviderSettings(context: Context) {
    private val appContext = context.applicationContext
    private val storageFile = File(appContext.noBackupFilesDir, "nova-ai-provider-settings.json")
    private val lockFile = File(appContext.noBackupFilesDir, "nova-ai-provider-settings.lock")
    private val legacyPrefs = appContext.getSharedPreferences("nova_ai_settings", Context.MODE_PRIVATE)

    fun provider(): AiProvider = runCatching {
        withStoreLock {
            val name = readEntries()["provider"] ?: AiProvider.PERPLEXITY.name
            runCatching { AiProvider.valueOf(name) }.getOrDefault(AiProvider.PERPLEXITY)
        }
    }.getOrDefault(AiProvider.PERPLEXITY)

    fun model(provider: AiProvider): String = runCatching {
        withStoreLock {
            readEntries()["model_${provider.name}"]?.takeIf { it.isNotBlank() } ?: provider.defaultModel
        }
    }.getOrDefault(provider.defaultModel)

    fun save(provider: AiProvider, model: String): Boolean = runCatching {
        withStoreLock {
            val entries = readEntries()
            entries["provider"] = provider.name
            entries["model_${provider.name}"] = model.trim().take(120).ifBlank { provider.defaultModel }
            writeEntries(entries)
        }
        true
    }.getOrDefault(false)

    /** A JVM lock plus an OS file lock serializes instances in one process and across Android processes. */
    private fun <T> withStoreLock(block: () -> T): T = synchronized(PROCESS_LOCK) {
        check(lockFile.parentFile?.let { it.mkdirs() || it.isDirectory } == true) { "Could not create the private settings directory." }
        java.io.RandomAccessFile(lockFile, "rw").use { lock -> lock.channel.lock().use { block() } }
    }

    private fun readEntries(): MutableMap<String, String> {
        if (storageFile.isFile) {
            return runCatching {
                val json = JSONObject(storageFile.readText(Charsets.UTF_8))
                val entries = linkedMapOf<String, String>()
                val keys = json.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    json.optString(key, null)?.let { entries[key] = it }
                }
                entries
            }.getOrDefault(linkedMapOf())
        }
        val migrated = linkedMapOf<String, String>()
        legacyPrefs.all.forEach { (key, value) -> if (value is String) migrated[key] = value }
        if (migrated.isNotEmpty()) {
            writeEntries(migrated)
            check(legacyPrefs.edit().clear().commit()) { "Could not finish provider-settings migration." }
        }
        return migrated
    }

    private fun writeEntries(entries: Map<String, String>) {
        val parent = storageFile.parentFile ?: error("Provider settings directory is unavailable.")
        check(parent.mkdirs() || parent.isDirectory) { "Could not create the private settings directory." }
        val temporary = File(parent, "${storageFile.name}.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temporary).use { output ->
                val json = JSONObject().apply { entries.forEach { (key, value) -> put(key, value) } }
                output.write(json.toString().toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            try {
                Files.move(temporary.toPath(), storageFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary.toPath(), storageFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            temporary.delete()
        }
    }

    private companion object { val PROCESS_LOCK = Any() }
}
