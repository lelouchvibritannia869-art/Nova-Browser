package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class EngineSelectionPolicyTest {
    @Test fun normalTabsPreferCefrium() {
        assertEquals(EngineType.CEFRIUM, EngineSelectionPolicy.preferredEngine(TabMode.NORMAL))
    }
    @Test fun privateAndGuestTabsRemainOnGecko() {
        assertEquals(EngineType.GECKO, EngineSelectionPolicy.preferredEngine(TabMode.PRIVATE))
        assertEquals(EngineType.GECKO, EngineSelectionPolicy.preferredEngine(TabMode.GUEST))
    }
}
