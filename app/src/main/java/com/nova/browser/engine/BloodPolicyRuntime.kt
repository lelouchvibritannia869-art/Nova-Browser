package com.nova.browser.engine

/**
 * Blood-first dispatch for deterministic policies.
 *
 * A null result means the Blood ABI is unavailable or returned an invalid
 * sentinel. Callers must then execute their unchanged Kotlin implementation.
 * Platform and security-sensitive operations must never depend on this helper.
 */
internal object BloodPolicyRuntime {
    /**
     * Returns only non-negative native results. Linkage failures are expected
     * on ABIs where the optional Blood library is not packaged.
     */
    internal fun intOrNull(call: () -> Int): Int? = try {
        call().takeIf { it >= 0 }
    } catch (_: LinkageError) {
        null
    } catch (_: RuntimeException) {
        null
    }
}
