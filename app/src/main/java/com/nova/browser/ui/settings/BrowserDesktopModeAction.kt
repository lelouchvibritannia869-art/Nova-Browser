package com.nova.browser.ui.settings

/** Applies desktop mode to the engine that is current when the user toggles the setting. */
internal class BrowserDesktopModeAction(
    private val updateStoredMode: (Boolean) -> Unit,
    private val applyToCurrentEngine: (Boolean) -> Unit
) {
    fun setEnabled(enabled: Boolean) {
        updateStoredMode(enabled)
        applyToCurrentEngine(enabled)
    }
}
