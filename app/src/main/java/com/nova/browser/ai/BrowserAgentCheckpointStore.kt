package com.nova.browser.ai

import android.content.Context
import com.nova.browser.engine.TabMode
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** Encrypted Normal-tab checkpoints. Private and Guest tasks are never persisted. */
class BrowserAgentCheckpointStore(context: Context) {
    private val store = AiEncryptedStore(context, "agent-checkpoint.bin", "nova_agent_checkpoint_v1")
    @Synchronized fun save(task: BrowserAgentTask, tabId: String, mode: TabMode, dispatching: Boolean = false) {
        if (mode != TabMode.NORMAL) return
        store.write(JSONObject().put("tab", digest(tabId)).put("at", System.currentTimeMillis())
            .put("dispatching", dispatching).put("task", taskJson(task)).toString().toByteArray())
    }
    @Synchronized fun load(tabId: String): BrowserAgentTask? {
        val root = runCatching { store.read()?.toString(Charsets.UTF_8)?.let(::JSONObject) }.getOrNull() ?: return null
        if (root.optString("tab") != digest(tabId) || System.currentTimeMillis() - root.optLong("at") !in 0..MAX_AGE) return null
        val task = runCatching { parseTask(root.getJSONObject("task")) }.getOrNull() ?: return null
        if (task.status in setOf(BrowserAgentTaskStatus.COMPLETED, BrowserAgentTaskStatus.CANCELLED, BrowserAgentTaskStatus.NEEDS_CLARIFICATION)) return null
        val outcomeMayBeUnknown = task.failureMessage?.let { message ->
            message.contains("may have taken effect", ignoreCase = true) ||
                message.contains("result is unknown", ignoreCase = true) ||
                message.contains("outcome is unknown", ignoreCase = true)
        } == true
        return if (root.optBoolean("dispatching") || outcomeMayBeUnknown) task.copy(
            status = BrowserAgentTaskStatus.FAILED,
            requiresResumeObservation = false,
            failureMessage = task.failureMessage
                ?: "Nova stopped during action dispatch. The result is unknown; check the page before starting again."
        ) else task.copy(status = BrowserAgentTaskStatus.READY, requiresResumeObservation = true)
    }
    @Synchronized fun clear() = store.clear()
    private fun taskJson(t: BrowserAgentTask) = JSONObject().put("id", t.id).put("summary", t.summary).put("instruction", t.userInstruction)
        .put("status", t.status.name).put("next", t.nextStepIndex).put("failure", t.failureMessage).put("replans", t.replanCount)
        .put("steps", actionsJson(t.steps)).put("done", actionsJson(t.completedActions))
    private fun parseTask(j: JSONObject): BrowserAgentTask {
        val steps = parseActions(j.getJSONArray("steps")); val status = runCatching { BrowserAgentTaskStatus.valueOf(j.getString("status")) }.getOrDefault(BrowserAgentTaskStatus.FAILED)
        return BrowserAgentTask(id = j.getString("id"), summary = j.getString("summary"), steps = steps, status = status,
            nextStepIndex = j.optInt("next").coerceIn(0, steps.size), failureMessage = j.optString("failure").takeIf { it.isNotBlank() && it != "null" },
            userInstruction = j.optString("instruction"), completedActions = parseActions(j.optJSONArray("done") ?: JSONArray()), replanCount = j.optInt("replans").coerceIn(0, 10))
    }
    private fun actionsJson(list: List<BrowserAgentAction>) = JSONArray().apply { list.take(20).forEach { a ->
        put(JSONObject().put("id", a.id).put("type", a.type.name).put("description", a.description.take(240)).put("args", JSONObject(a.arguments)))
    } }
    private fun parseActions(array: JSONArray): List<BrowserAgentAction> {
        require(array.length() <= 20); return (0 until array.length()).map { i ->
            val a = array.getJSONObject(i); val args = a.optJSONObject("args") ?: JSONObject(); require(args.length() <= 12)
            val map = linkedMapOf<String,String>(); val keys = args.keys(); while (keys.hasNext()) { val k = keys.next(); map[k] = args.optString(k).take(2048) }
            BrowserAgentAction(id = a.optString("id"), type = BrowserAgentActionType.valueOf(a.getString("type")), description = a.getString("description").take(240), arguments = map)
        }
    }
    private fun digest(v: String) = MessageDigest.getInstance("SHA-256").digest(v.toByteArray()).joinToString("") { "%02x".format(it) }
    private companion object { const val MAX_AGE = 24 * 60 * 60 * 1000L }
}
