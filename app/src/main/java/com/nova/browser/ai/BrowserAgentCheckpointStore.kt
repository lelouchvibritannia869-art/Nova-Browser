package com.nova.browser.ai

import android.content.Context
import com.nova.browser.engine.TabMode
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.io.File

/** Encrypted Normal-tab checkpoints. Private and Guest tasks are never persisted. */
class BrowserAgentCheckpointStore(context: Context) {
    private val appContext = context.applicationContext
    init { cleanupExpiredCheckpoints() }
    private fun storeFor(tabId: String) = AiEncryptedStore(appContext, "agent-checkpoint-${digest(tabId)}.bin", "nova_agent_checkpoint_${digest(tabId).take(24)}")
    @Synchronized fun save(task: BrowserAgentTask, tabId: String, mode: TabMode, dispatching: Boolean = false) {
        if (mode != TabMode.NORMAL) return
        storeFor(tabId).write(JSONObject().put("tab", digest(tabId)).put("at", System.currentTimeMillis())
            .put("dispatching", dispatching).put("task", taskJson(task)).toString().toByteArray())
    }
    @Synchronized fun load(tabId: String): BrowserAgentTask? {
        val store = storeFor(tabId)
        val root = runCatching { store.read()?.toString(Charsets.UTF_8)?.let(::JSONObject) }.getOrNull() ?: return null
        if (root.optString("tab") != digest(tabId) || System.currentTimeMillis() - root.optLong("at") !in 0..MAX_AGE) {
            runCatching { store.clear() }
            return null
        }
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
    @Synchronized fun clear(tabId: String) = storeFor(tabId).clear()

    /** Remove expired or corrupt encrypted checkpoint files and their Keystore aliases. */
    @Synchronized private fun cleanupExpiredCheckpoints() {
        val dir = File(appContext.noBackupFilesDir, "nova-ai-private")
        val checkpointName = Regex("^agent-checkpoint-([a-f0-9]{64})\\.bin$")
        dir.listFiles()?.forEach { file ->
            val match = checkpointName.matchEntire(file.name) ?: return@forEach
            val hash = match.groupValues[1]
            val store = AiEncryptedStore(appContext, file.name, "nova_agent_checkpoint_" + hash.take(24))
            val expiredOrInvalid = runCatching {
                val root = store.read()?.toString(Charsets.UTF_8)?.let(::JSONObject) ?: return@runCatching true
                System.currentTimeMillis() - root.optLong("at", 0L) !in 0..MAX_AGE
            }.getOrDefault(true)
            if (expiredOrInvalid) runCatching { store.clear() }
        }
    }

    private fun taskJson(t: BrowserAgentTask) = JSONObject().put("id", t.id).put("summary", t.summary).put("instruction", t.userInstruction)
        .put("status", t.status.name).put("next", t.nextStepIndex).put("failure", t.failureMessage).put("replans", t.replanCount)
        .put("normalPermission", t.normalPermission.name)
        .put("steps", actionsJson(t.steps)).put("done", actionsJson(t.completedActions))
        .put("sources", JSONArray().apply { t.researchSources.take(6).forEach { put(JSONObject().put("url", it.url.take(1_000)).put("text", it.text.take(3_000))) } })
    private fun parseTask(j: JSONObject): BrowserAgentTask {
        val steps = parseActions(j.getJSONArray("steps")); val status = runCatching { BrowserAgentTaskStatus.valueOf(j.getString("status")) }.getOrDefault(BrowserAgentTaskStatus.FAILED)
        return BrowserAgentTask(id = j.getString("id"), summary = j.getString("summary"), steps = steps, status = status,
            nextStepIndex = j.optInt("next").coerceIn(0, steps.size), failureMessage = j.optString("failure").takeIf { it.isNotBlank() && it != "null" },
            userInstruction = j.optString("instruction"), completedActions = parseActions(j.optJSONArray("done") ?: JSONArray()), replanCount = j.optInt("replans").coerceIn(0, 10),
            normalPermission = runCatching { NormalBrowserAgentPermission.valueOf(j.optString("normalPermission")) }
                .getOrDefault(NormalBrowserAgentPermission.BALANCED),
            researchSources = (j.optJSONArray("sources") ?: JSONArray()).let { array ->
                (0 until minOf(array.length(), 6)).mapNotNull { index -> array.optJSONObject(index)?.let { source ->
                    val url = source.optString("url").take(1_000)
                    val text = source.optString("text").take(3_000)
                    if (url.startsWith("https://") || url.startsWith("http://")) BrowserAgentResearchSource(url, text) else null
                } }
            })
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
