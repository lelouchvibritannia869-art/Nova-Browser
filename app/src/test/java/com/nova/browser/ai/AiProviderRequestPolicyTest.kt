package com.nova.browser.ai

import com.nova.browser.engine.TabMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProviderRequestPolicyTest {
    @Test
    fun blocksGuestProviderRequestsRegardlessOfTabAndEngineState() {
        for (active in listOf(false, true)) {
            for (sameEngine in listOf(false, true)) {
                assertFalse(AiProviderRequestPolicy.canSend(TabMode.GUEST, active, sameEngine))
            }
        }
    }

    @Test
    fun allowsNormalAndPrivateRequestsOnlyForTheirOriginalActiveEngine() {
        assertTrue(AiProviderRequestPolicy.canSend(TabMode.NORMAL, true, true))
        assertTrue(AiProviderRequestPolicy.canSend(TabMode.PRIVATE, true, true))
        assertFalse(AiProviderRequestPolicy.canSend(TabMode.NORMAL, false, true))
        assertFalse(AiProviderRequestPolicy.canSend(TabMode.NORMAL, true, false))
        assertFalse(AiProviderRequestPolicy.canSend(TabMode.PRIVATE, false, true))
        assertFalse(AiProviderRequestPolicy.canSend(TabMode.PRIVATE, true, false))
    }
}
