package com.nova.browser.engine

/** Policy governing Normal-mode dual-pane Split View within Nova's live-engine memory budget. */
object SplitViewPolicy {
    data class Decision(val allowed: Boolean, val reason: String? = null)

    fun canEnter(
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
            return Decision(
                allowed = false,
                reason = "Split view is available only for Normal browsing tabs."
            )
        }
        if (secondaryTab == null || secondaryTab.mode != TabMode.NORMAL) {
            return Decision(
                allowed = false,
                reason = "Select another Normal tab to open in split view."
            )
        }
        if (primaryTab.id == secondaryTab.id) {
            return Decision(
                allowed = false,
                reason = "Split view requires two different tabs."
            )
        }
        return Decision(allowed = true)
    }

    fun shouldExitOnBudgetChange(liveEngineLimit: Int, primaryTab: BrowserTab?, secondaryTab: BrowserTab?): Boolean =
        !canEnter(liveEngineLimit, primaryTab, secondaryTab).allowed
}
