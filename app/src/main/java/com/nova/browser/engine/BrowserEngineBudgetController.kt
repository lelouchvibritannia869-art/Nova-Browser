package com.nova.browser.engine

import android.app.Activity
import android.app.ActivityManager

/** Keeps device-memory and background-engine eviction decisions out of MainActivity. */
internal object BrowserEngineBudgetController {
    fun maxLiveEngines(activity: Activity, memoryPressure: Boolean): Int {
        val manager = activity.getSystemService(ActivityManager::class.java) ?: return 1
        val memoryInfo = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        val totalRamMb = memoryInfo.totalMem / (1024L * 1024L)
        return MemoryBudgetPolicy.maxLiveEngines(totalRamMb, manager.memoryClass, manager.isLowRamDevice, memoryPressure)
    }

    fun evictionCandidate(engineIds: Collection<String>, tabManager: BrowserTabManager, pinnedIds: Set<String>): String? =
        engineIds.asSequence()
            .filter { id -> id != tabManager.activeTabId && id !in pinnedIds &&
                BrowserEngineEvictionPolicy.canEvict(tabManager.find(id)?.mode, isActive = false) }
            .minByOrNull { id -> tabManager.find(id)?.lastAccessedAt ?: Long.MIN_VALUE }
}
