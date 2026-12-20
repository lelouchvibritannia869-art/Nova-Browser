package com.nova.browser.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiConversationGenerationRegistryTest {
    @Test fun startsAtZeroAndInvalidationAdvancesOnlyTheSelectedTab() {
        val first = "registry-test-first"
        val second = "registry-test-second"

        assertEquals(0L, AiConversationGenerationRegistry.generation(first))
        assertEquals(0L, AiConversationGenerationRegistry.generation(second))
        assertEquals(1L, AiConversationGenerationRegistry.invalidate(first))
        assertEquals(1L, AiConversationGenerationRegistry.generation(first))
        assertEquals(0L, AiConversationGenerationRegistry.generation(second))
    }

    @Test fun tracksInFlightTabsIndependently() {
        val first = "registry-test-flight-first"
        val second = "registry-test-flight-second"
        AiConversationGenerationRegistry.inFlightTabs.remove(first)
        AiConversationGenerationRegistry.inFlightTabs.remove(second)

        assertTrue(AiConversationGenerationRegistry.inFlightTabs.add(first))
        assertFalse(AiConversationGenerationRegistry.inFlightTabs.add(first))
        assertTrue(AiConversationGenerationRegistry.inFlightTabs.add(second))
        AiConversationGenerationRegistry.inFlightTabs.remove(first)
        assertFalse(AiConversationGenerationRegistry.inFlightTabs.contains(first))
        assertTrue(AiConversationGenerationRegistry.inFlightTabs.contains(second))
        AiConversationGenerationRegistry.inFlightTabs.remove(second)
    }
}
