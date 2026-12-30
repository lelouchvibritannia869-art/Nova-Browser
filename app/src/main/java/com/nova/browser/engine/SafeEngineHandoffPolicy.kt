package com.nova.browser.engine

internal object SafeEngineHandoffPolicy {
    fun nextIsSafe(
        previousWasGet: Boolean,
        method: String,
        isMainFrame: Boolean,
        isRedirect: Boolean
    ): Boolean {
        val methodIsGet = method.equals("GET", true)
        val blood = BloodPolicyRuntime.intOrNull {
            BloodPolicyNative.nativeNextHandoffSafe(
                previousWasGet,
                methodIsGet,
                isMainFrame,
                isRedirect
            )
        }
        return when (blood) {
            0 -> false
            1 -> true
            else -> if (!isMainFrame) previousWasGet else if (isRedirect) previousWasGet && methodIsGet else methodIsGet
        }
    }
}
