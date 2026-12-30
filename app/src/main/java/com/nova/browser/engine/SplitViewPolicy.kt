package com.nova.browser.engine

/** Policy governing Normal-mode dual-pane Split View within Nova's live-engine memory budget. */
internal object SplitViewPolicy {
    data class Decision(val allowed: Boolean, val reason: String? = null)

    fun canEnter(
        liveEngineLimit: Int,
        primaryTab: BrowserTab?,
        secondaryTab: BrowserTab?
    ): Decision {
        val blood = BloodPolicyRuntime.intOrNull {
            BloodPolicyNative.nativeSplitViewCanEnter(
                liveEngineLimit,
                primaryTab?.mode == TabMode.NORMAL,
                secondaryTab?.mode == TabMode.NORMAL,
                primaryTab != null && secondaryTab != null && primaryTab.id != secondaryTab.id
            )
        }
        if (blood == 1) return Decision(allowed = true)
        if (blood == 0) {
            // Keep the established user-facing reason from the Kotlin reference.
            return kotlinDecision(liveEngineLimit, primaryTab, secondaryTab)
        }
        return kotlinDecision(liveEngineLimit, primaryTab, secondaryTab)
    }

    fun shouldExitOnBudgetChange(
        liveEngineLimit: Int,
        primaryTab: BrowserTab?,
        secondaryTab: BrowserTab?
    ): Boolean = !canEnter(liveEngineLimit, primaryTab, secondaryTab).allowed

    private fun kotlinDecision(
        liveEngineLimit: Int,
        primaryTab: BrowserTab?,
        secondaryTab: BrowserTab?
    ): Decision {
        if (liveEngineLimit < 2) {
            return Decision(
                allowed = false,
                reason = "Split view requires more than 5 GB RAM to keep two live browser engines safely."
            )
        }
        if (primaryTab == null || primaryTab.mode != TabMode.NORMAL) {
            return Decision(allowed = false, reason = "Split view is available only for Normal browsing tabs.")
        }
        if (secondaryTab == null || secondaryTab.mode != TabMode.NORMAL) {
            return Decision(allowed = false, reason = "Select another Normal tab to open in split view.")
        }
        if (primaryTab.id == secondaryTab.id) {
            return Decision(allowed = false, reason = "Split view requires two different tabs.")
        }
        return Decision(allowed = true)
    }
}
