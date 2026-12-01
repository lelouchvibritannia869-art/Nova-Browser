package com.nova.browser.ai

import com.nova.browser.engine.TabMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProviderRequestPolicyTest {
    @Test
    fun blocksEveryGuestProviderRequest() {
        assertFalse(AiProviderRequestPolicy.canSend(TabMode.GUEST, true, true))
    }

    @Test
    fun allowsNormalAndPrivateRequestsOnlyForTheirOriginalActiveEngine() {
        assertTrue(AiProviderRequestPolicy.canSend(TabMode.NORMAL, true, true))
        assertTrue(AiProviderRequestPolicy.canSend(TabMode.PRIVATE, true, true))
        assertFalse(AiProviderRequestPolicy.canSend(TabMode.NORMAL, false, true))
        assertFalse(AiProviderRequestPolicy.canSend(TabMode.NORMAL, true, false))
    }
}
