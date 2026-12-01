package com.nova.browser.ai

import android.content.Context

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

class AiProviderSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("nova_ai_settings", Context.MODE_PRIVATE)
    fun provider(): AiProvider = runCatching { AiProvider.valueOf(prefs.getString("provider", AiProvider.PERPLEXITY.name)!!) }
        .getOrDefault(AiProvider.PERPLEXITY)
    fun model(provider: AiProvider): String = prefs.getString("model_${provider.name}", null)?.takeIf { it.isNotBlank() } ?: provider.defaultModel
    fun save(provider: AiProvider, model: String) {
        prefs.edit().putString("provider", provider.name)
            .putString("model_${provider.name}", model.trim().take(120).ifBlank { provider.defaultModel }).apply()
    }
}
