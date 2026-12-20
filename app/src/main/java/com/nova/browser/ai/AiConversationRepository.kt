package com.nova.browser.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

data class AiAttachment(val mimeType: String, val base64Data: String, val displayName: String)
data class AiMessage(val role: String, val content: String, val createdAt: Long = System.currentTimeMillis(), val attachments: List<AiAttachment> = emptyList())

/** Normal-tab AI chats persist per tab. Private and Guest conversations stay memory-only. */
class AiConversationRepository(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("nova_ai_conversations", Context.MODE_PRIVATE)
    private val ephemeral = ConcurrentHashMap<String, MutableList<AiMessage>>()

    fun messages(tabId: String, persistent: Boolean): List<AiMessage> = synchronized(lock(tabId)) {
        if (!persistent) return@synchronized ephemeral[tabId]?.toList().orEmpty()
        val array = runCatching { JSONArray(prefs.getString(key(tabId), "[]")) }.getOrDefault(JSONArray())
        (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.let { AiMessage(it.optString("role"), it.optString("content"), it.optLong("createdAt")) }
        }.filter { it.role == "user" || it.role == "assistant" }.takeLast(MAX_MESSAGES)
    }

    fun append(tabId: String, message: AiMessage, persistent: Boolean) = synchronized(lock(tabId)) {
        if (!persistent) {
            val items = ephemeral.getOrPut(tabId) { mutableListOf() }
            items += message
            while (items.size > MAX_MESSAGES) items.removeAt(0)
        } else {
            val items = messages(tabId, true).toMutableList().apply { add(message) }.takeLast(MAX_MESSAGES)
            val array = JSONArray()
            items.forEach { array.put(JSONObject().put("role", it.role).put("content", it.content).put("createdAt", it.createdAt)) }
            prefs.edit().putString(key(tabId), array.toString()).apply()
        }
    }

    fun clear(tabId: String, persistent: Boolean) {
        synchronized(lock(tabId)) {
            if (persistent) prefs.edit().remove(key(tabId)).apply() else ephemeral.remove(tabId)
        }
    }

    private fun lock(id: String) = id.intern()
    private fun key(id: String) = "tab_${id.take(96)}"
    private companion object { const val MAX_MESSAGES = 40 }
}
