package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class MemoryBudgetPolicyTest {
    @Test fun fourGigabytePhonesKeepOnlyOneLiveNativeEngine() {
        assertEquals(1, MemoryBudgetPolicy.maxLiveEngines(totalRamMb = 4_096, memoryClassMb = 256, isLowRamDevice = false))
        assertEquals(1, MemoryBudgetPolicy.maxLiveEngines(totalRamMb = 4_096, memoryClassMb = 384, isLowRamDevice = false))
    }

    @Test fun largerDevicesMayKeepTwoEnginesButPressureAlwaysReducesToOne() {
        assertEquals(2, MemoryBudgetPolicy.maxLiveEngines(totalRamMb = 8_192, memoryClassMb = 384, isLowRamDevice = false))
        assertEquals(1, MemoryBudgetPolicy.maxLiveEngines(totalRamMb = 8_192, memoryClassMb = 512, isLowRamDevice = false, memoryPressure = true))
        assertEquals(1, MemoryBudgetPolicy.maxLiveEngines(totalRamMb = 8_192, memoryClassMb = 512, isLowRamDevice = true))
    }
}
