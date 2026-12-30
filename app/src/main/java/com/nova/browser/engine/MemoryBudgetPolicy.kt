package com.nova.browser.engine

/** Conservative native-engine cap for low-memory phones and Android memory-pressure callbacks. */
object MemoryBudgetPolicy {
    fun maxLiveEngines(
        totalRamMb: Long,
        memoryClassMb: Int,
        isLowRamDevice: Boolean,
        memoryPressure: Boolean = false
    ): Int {
        val blood = BloodPolicyRuntime.intOrNull {
            BloodPolicyNative.nativeMaxLiveEngines(
                totalRamMb,
                memoryClassMb,
                isLowRamDevice,
                memoryPressure
            )
        }
        return blood?.takeIf { it in 1..2 } ?: if (
            isLowRamDevice || memoryPressure || totalRamMb <= 5_120L || memoryClassMb <= 256
        ) 1 else 2
    }
}
