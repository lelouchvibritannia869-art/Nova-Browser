package com.nova.browser.engine

object EngineSelectionPolicy {
    fun preferredEngine(mode: TabMode): EngineType =
        if (mode == TabMode.NORMAL) EngineType.CEFRIUM else EngineType.GECKO
}
