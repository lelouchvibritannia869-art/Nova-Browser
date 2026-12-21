package com.nova.browser.engine

object SafeEngineHandoffPolicy {
    fun nextIsSafe(previousWasGet: Boolean, method: String, isMainFrame: Boolean, isRedirect: Boolean): Boolean {
        if (!isMainFrame) return previousWasGet
        val get = method.equals("GET", true)
        return if (isRedirect) previousWasGet && get else get
    }
}
