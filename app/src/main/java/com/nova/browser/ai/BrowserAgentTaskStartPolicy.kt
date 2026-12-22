package com.nova.browser.engine

/** A validated tab snapshot and the active ID selected for that snapshot. */
internal data class BrowserTabRestoreSnapshot(
    val tabs: List<BrowserTab>,
    val activeTabId: String?
)

/** Owns restoration rules shared by startup and cloud-sync refresh. */
internal object BrowserTabRestorePolicy {
    fun initial(restoredTabs: List<BrowserTab>, persistedActiveId: String?): BrowserTabRestoreSnapshot {
        val normalTabs = restoredTabs.filter { it.mode == TabMode.NORMAL }.distinctBy { it.id }
            .take(BrowserTabManager.MAX_NORMAL_TABS)
        val activeId = persistedActiveId?.takeIf { id -> normalTabs.any { it.id == id } }
            ?: normalTabs.firstOrNull()?.id
        return BrowserTabRestoreSnapshot(normalTabs, activeId)
    }

    fun afterSync(
        restoredTabs: List<BrowserTab>,
        existingTabs: List<BrowserTab>,
        existingActiveId: String?,
        persistedActiveId: String?
    ): BrowserTabRestoreSnapshot {
        val normalTabs = restoredTabs.filter { it.mode == TabMode.NORMAL }
        val ephemeralTabs = existingTabs.filter { it.mode != TabMode.NORMAL }
        val tabs = (normalTabs + ephemeralTabs).distinctBy { it.id }
            .let { combined ->
                val normal = combined.filter { it.mode == TabMode.NORMAL }
                    .take(BrowserTabManager.MAX_NORMAL_TABS)
                normal + combined.filter { it.mode != TabMode.NORMAL }
            }
        val activeEphemeral = existingActiveId?.takeIf { id ->
            tabs.any { it.id == id && it.mode != TabMode.NORMAL }
        }
        val activeNormal = persistedActiveId?.takeIf { id ->
            tabs.any { it.id == id && it.mode == TabMode.NORMAL }
        }
        return BrowserTabRestoreSnapshot(tabs, activeEphemeral ?: activeNormal ?: tabs.firstOrNull()?.id)
    }
}
