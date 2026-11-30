package com.nova.browser.data
import android.content.Context
import com.nova.browser.engine.BrowserTab
import com.nova.browser.engine.EngineType
import com.nova.browser.engine.TabMode
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class TabRepository(context: Context) {
    private val prefs = context.getSharedPreferences("nova_tabs", Context.MODE_PRIVATE)
    @Synchronized fun restore(): List<BrowserTab> = runCatching {
        val array = JSONArray(prefs.getString(KEY_TABS, "[]"))
        buildList { for (i in 0 until array.length()) {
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
        } }
    }.getOrDefault(emptyList())
    @Synchronized fun restoreActiveId(): String? = prefs.getString(KEY_ACTIVE, null)
    @Synchronized fun save(tabs: List<BrowserTab>, activeId: String?) {
        val array = JSONArray()
        tabs.filter { it.mode == TabMode.NORMAL }.forEach { tab ->
            array.put(JSONObject().put("id", tab.id).put("url", tab.url).put("title", tab.title)
                .put("engine", tab.engine.name).put("mode", TabMode.NORMAL.name)
                .put("lastAccessedAt", tab.lastAccessedAt).put("groupName", tab.groupName).put("workspace", tab.workspace).put("engineOverride", tab.engineOverride))
        }
        val normalIds = tabs.filter { it.mode == TabMode.NORMAL }.map { it.id }.toSet()
        val activeNormal = activeId?.takeIf { it in normalIds }
            ?: prefs.getString(KEY_ACTIVE, null)?.takeIf { it in normalIds }
            ?: tabs.firstOrNull { it.mode == TabMode.NORMAL }?.id
        prefs.edit().putString(KEY_TABS, array.toString()).putString(KEY_ACTIVE, activeNormal).apply()
    }
    private companion object { const val KEY_TABS = "normal_tabs"; const val KEY_ACTIVE = "active_normal_tab" }
}
