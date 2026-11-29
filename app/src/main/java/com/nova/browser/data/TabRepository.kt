package com.nova.browser.data

import android.content.Context
import com.nova.browser.engine.BrowserTab
import com.nova.browser.engine.EngineType
import com.nova.browser.engine.TabMode
import org.json.JSONArray
import org.json.JSONObject

/** Normal tabs persist; private and guest tabs are intentionally excluded. */
class TabRepository(context: Context) {
    private val prefs = context.getSharedPreferences("nova_tabs", Context.MODE_PRIVATE)

    @Synchronized
    fun restore(): List<BrowserTab> = runCatching {
        val array = JSONArray(prefs.getString(KEY_TABS, "[]"))
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val mode = runCatching { TabMode.valueOf(item.optString("mode", "NORMAL")) }
                    .getOrDefault(TabMode.NORMAL)
                if (mode != TabMode.NORMAL) continue
                val engine = runCatching { EngineType.valueOf(item.optString("engine", "GECKO")) }
                    .getOrDefault(EngineType.GECKO)
                add(BrowserTab(item.optString("id"), item.optString("url", "about:home"),
                    item.optString("title", "New tab"), engine, TabMode.NORMAL,
                    lastAccessedAt = item.optLong("lastAccessedAt")))
            }
        }
    }.getOrDefault(emptyList())

    @Synchronized
    fun save(tabs: List<BrowserTab>) {
        val array = JSONArray()
        tabs.filter { it.mode == TabMode.NORMAL }.take(MAX_TABS).forEach { tab ->
            array.put(JSONObject().put("id", tab.id).put("url", tab.url).put("title", tab.title)
                .put("engine", tab.engine.name).put("mode", tab.mode.name)
                .put("lastAccessedAt", tab.lastAccessedAt))
        }
        prefs.edit().putString(KEY_TABS, array.toString()).apply()
    }

    private companion object { const val KEY_TABS = "normal_tabs"; const val MAX_TABS = 50 }
}
