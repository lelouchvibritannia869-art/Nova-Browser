package com.nova.browser.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

data class AiAttachment(val mimeType: String, val base64Data: String, val displayName: String)
data class AiMessage(val role: String, val content: String, val createdAt: Long = System.currentTimeMillis(), val attachments: List<AiAttachment> = emptyList())

/** Attach image bytes to the current request only; older chat turns remain text-only. */
internal fun attachCurrentRequestAttachments(stored: List<AiMessage>, attachments: Map<Long, List<AiAttachment>>): List<AiMessage> {
    val latest = stored.lastOrNull() ?: return stored
    val current = attachments[latest.createdAt].orEmpty()
    if (current.isEmpty()) return stored
    return stored.dropLast(1) + latest.copy(attachments = current)
}

/** Normal-tab AI chats persist per tab. Private and Guest conversations stay memory-only. */
class AiConversationRepository(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("nova_ai_conversations", Context.MODE_PRIVATE)
    private val ephemeral = ConcurrentHashMap<String, MutableList<AiMessage>>()
    // Attachments remain in memory for this live chat session and are keyed to their user message.
    private val liveAttachments = ConcurrentHashMap<String, MutableMap<Long, List<AiAttachment>>>()

    fun messages(tabId: String, persistent: Boolean): List<AiMessage> = synchronized(lock(tabId)) {
        val stored = if (!persistent) ephemeral[tabId]?.toList().orEmpty() else {
            val array = runCatching { JSONArray(prefs.getString(key(tabId), "[]")) }.getOrDefault(JSONArray())
            (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.let { AiMessage(it.optString("role"), it.optString("content"), it.optLong("createdAt")) }
            }.filter { it.role == "user" || it.role == "assistant" }.takeLast(MAX_MESSAGES)
        }
        attachCurrentRequestAttachments(stored, liveAttachments[tabId].orEmpty())
    }

    fun append(tabId: String, message: AiMessage, persistent: Boolean) = synchronized(lock(tabId)) {
        if (message.attachments.isNotEmpty()) {
            liveAttachments.computeIfAbsent(tabId) { ConcurrentHashMap() }[message.createdAt] = message.attachments
                .filter { it.mimeType in IMAGE_MIMES && it.base64Data.length <= MAX_ATTACHMENT_CHARS }
                .take(8)
            pruneAttachmentsToBudget(tabId)
        }
        if (!persistent) {
            val items = ephemeral.getOrPut(tabId) { mutableListOf() }
            // Attachment bytes live only in the separately budgeted map, never in message history.
            items += message.copy(attachments = emptyList())
            while (items.size > MAX_MESSAGES) items.removeAt(0)
            val retained = items.map { it.createdAt }.toSet()
            liveAttachments[tabId]?.keys?.retainAll(retained)
        } else {
            val items = messages(tabId, true).toMutableList().apply { add(message.copy(attachments = emptyList())) }.takeLast(MAX_MESSAGES)
            val retained = items.map { it.createdAt }.toSet()
            liveAttachments[tabId]?.keys?.retainAll(retained)
            val array = JSONArray()
            items.forEach { array.put(JSONObject().put("role", it.role).put("content", it.content).put("createdAt", it.createdAt)) }
            prefs.edit().putString(key(tabId), array.toString()).apply()
        }
        liveAttachments[tabId]?.keys?.removeAll { it != message.createdAt }
        if (liveAttachments[tabId]?.isEmpty() == true) liveAttachments.remove(tabId)
    }

    /** Keep the newest valid images within the same aggregate budget enforced by AiProviderClient. */
    private fun pruneAttachmentsToBudget(tabId: String) {
        val byMessage = liveAttachments[tabId] ?: return
        var remaining = MAX_TOTAL_ATTACHMENT_CHARS
        byMessage.keys.sortedDescending().forEach { messageTime ->
            val attachments = byMessage[messageTime].orEmpty()
            val retained = mutableListOf<AiAttachment>()
            for (attachment in attachments) {
                val size = attachment.base64Data.length.toLong()
                if (size <= remaining) {
                    retained += attachment
                    remaining -= size
                }
            }
            if (retained.isEmpty()) byMessage.remove(messageTime)
            else byMessage[messageTime] = retained
        }
    }

    fun clearLiveAttachments(tabId: String) {
        synchronized(lock(tabId)) { liveAttachments.remove(tabId) }
    }

    fun clear(tabId: String, persistent: Boolean) {
        synchronized(lock(tabId)) {
            if (persistent) prefs.edit().remove(key(tabId)).apply() else ephemeral.remove(tabId)
            liveAttachments.remove(tabId)
        }
    }

    private fun lock(id: String) = id.intern()
    private fun key(id: String) = "tab_${id.take(96)}"
    private companion object {
        const val MAX_MESSAGES = 40
        const val MAX_ATTACHMENT_CHARS = 6 * 1024 * 1024
        const val MAX_TOTAL_ATTACHMENT_CHARS = 12L * 1024 * 1024
        val IMAGE_MIMES = setOf("image/jpeg", "image/png", "image/webp")
    }
}
