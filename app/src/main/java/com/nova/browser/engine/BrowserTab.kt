package com.nova.browser.engine
import java.util.UUID

data class BrowserTab(
    val id: String = UUID.randomUUID().toString(), val url: String = "nova://home",
    val title: String = "New tab", val engine: EngineType = EngineType.CEFRIUM,
    val mode: TabMode = TabMode.NORMAL, val isLoading: Boolean = false, val progress: Int = 0,
    val lastAccessedAt: Long = System.currentTimeMillis(), val groupName: String? = null,
    val workspace: String = "Default", val engineOverride: Boolean = false
) { val isPrivate: Boolean get() = mode != TabMode.NORMAL }
