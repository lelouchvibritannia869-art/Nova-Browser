package com.nova.browser.engine

/** Ephemeral tabs retain their browser storage until the tab itself is closed. */
internal object BrowserEngineEvictionPolicy {
    fun canEvict(mode: TabMode?, isActive: Boolean): Boolean {
        val blood = BloodPolicyRuntime.intOrNull {
            BloodPolicyNative.nativeCanEvict(mode == TabMode.NORMAL, isActive)
        }
        return when (blood) {
            0 -> false
            1 -> true
            else -> !isActive && mode == TabMode.NORMAL
        }
    }
}
