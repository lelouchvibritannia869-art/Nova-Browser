package com.nova.browser.ai

import com.nova.browser.engine.TabMode

/** Prevent provider traffic from Guest pages whose browser route is Tor-only. */
internal object AiProviderRequestPolicy {
    fun canSend(mode: TabMode, isActiveTab: Boolean, isSameEngine: Boolean): Boolean =
        mode != TabMode.GUEST && isActiveTab && isSameEngine
}
