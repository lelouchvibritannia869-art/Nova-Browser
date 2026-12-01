package com.nova.browser.data

import android.content.Context
import com.nova.browser.engine.BrowserTab
import com.nova.browser.engine.BrowserTabManager
import com.nova.browser.engine.EngineType
import com.nova.browser.engine.TabMode
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class TabRepository(context: Context) {
    private val prefs = context.getSharedPreferences("nova_tabs", Context.MODE_PRIVATE)

    fun restore(): List<BrowserTab> = synchronized(BROWSER_STATE_LOCK) { restoreUnlocked() }

    private fun restoreUnlocked(): List<BrowserTab> = runCatching {
        val array = JSONArray(prefs.getString(KEY_TABS, "[]"))
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val mode = runCatching { TabMode.valueOf(item.optString("mode", "NORMAL")) }.getOrDefault(TabMode.NORMAL)
                if (mode != TabMode.NORMAL) continue
                val engine = runCatching { EngineType.valueOf(item.optString("engine", "GECKO")) }.getOrDefault(EngineType.GECKO)
                add(BrowserTab(id = item.optString("id").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                    url = item.optString("url", "nova://home").ifBlank { "nova://home" },
                    title = item.optString("title", "New tab").ifBlank { "New tab" }, engine = engine,
                    mode = TabMode.NORMAL, lastAccessedAt = item.optLong("lastAccessedAt", System.currentTimeMillis()),
                    groupName = item.optString("groupName").takeIf { it.isNotBlank() },
                    workspace = item.optString("workspace", "Default").ifBlank { "Default" },
                    engineOverride = item.optBoolean("engineOverride", false)))
            }
        }
    }.getOrDefault(emptyList())

    fun restoreActiveId(): String? = synchronized(BROWSER_STATE_LOCK) { prefs.getString(KEY_ACTIVE, null) }

    /** Merge-save protects tabs added by sync from stale UI snapshots. */
    fun save(tabs: List<BrowserTab>, activeId: String?, removedIds: Set<String> = emptySet()) = synchronized(BROWSER_STATE_LOCK) {
        val merged = mergeTabSnapshots(tabs, restoreUnlocked(), removedIds)
        writeUnlocked(merged, activeId)
    }

    /** Explicit replacement is reserved for validated sync imports. */
    fun replaceAll(tabs: List<BrowserTab>, activeId: String?) = synchronized(BROWSER_STATE_LOCK) {
        writeUnlocked(tabs.filter { it.mode == TabMode.NORMAL }, activeId)
    }

    private fun writeUnlocked(tabs: List<BrowserTab>, activeId: String?) {
        val normal = tabs.filter { it.mode == TabMode.NORMAL }.distinctBy { it.id }
        val array = JSONArray()
        normal.forEach { tab ->
            array.put(JSONObject().put("id", tab.id).put("url", tab.url).put("title", tab.title)
                .put("engine", tab.engine.name).put("mode", TabMode.NORMAL.name)
                .put("lastAccessedAt", tab.lastAccessedAt).put("groupName", tab.groupName)
                .put("workspace", tab.workspace).put("engineOverride", tab.engineOverride))
        }
        val normalIds = normal.map { it.id }.toSet()
        val activeNormal = activeId?.takeIf { it in normalIds }
            ?: prefs.getString(KEY_ACTIVE, null)?.takeIf { it in normalIds }
            ?: normal.firstOrNull()?.id
        check(prefs.edit().putString(KEY_TABS, array.toString()).putString(KEY_ACTIVE, activeNormal).commit()) {
            "Could not save browser tabs"
        }
    }

    companion object {
        private const val KEY_TABS = "normal_tabs"
        private const val KEY_ACTIVE = "active_normal_tab"

        internal fun mergeTabSnapshots(
            current: List<BrowserTab>,
            persisted: List<BrowserTab>,
            removedIds: Set<String> = emptySet()
        ): List<BrowserTab> {
            val persistedById = persisted.filter { it.mode == TabMode.NORMAL }.associateBy { it.id }
            val incoming = current.filter { it.mode == TabMode.NORMAL }.map { candidate ->
                val stored = persistedById[candidate.id]
                if (stored != null && stored.lastAccessedAt > candidate.lastAccessedAt) stored else candidate
            }
            val incomingIds = incoming.map { it.id }.toSet()
            val retained = persisted.filter { it.mode == TabMode.NORMAL && it.id !in incomingIds && it.id !in removedIds }
            return (incoming + retained).distinctBy { it.id }
                .sortedByDescending { it.lastAccessedAt }
                .take(BrowserTabManager.MAX_NORMAL_TABS)
        }
    }
}
