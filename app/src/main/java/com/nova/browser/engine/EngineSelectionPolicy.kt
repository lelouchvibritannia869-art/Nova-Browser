package com.nova.browser.engine

internal object EngineSelectionPolicy {
    fun preferredEngine(mode: TabMode): EngineType {
        val modeCode = when (mode) {
            TabMode.NORMAL -> 0
            TabMode.PRIVATE -> 1
            TabMode.GUEST -> 2
        }
        val blood = BloodPolicyRuntime.intOrNull {
            BloodPolicyNative.nativePreferredEngine(modeCode)
        }
        return when (blood) {
            0 -> EngineType.CEFRIUM
            1 -> EngineType.GECKO
            else -> if (mode == TabMode.NORMAL) EngineType.CEFRIUM else EngineType.GECKO
        }
    }
}
