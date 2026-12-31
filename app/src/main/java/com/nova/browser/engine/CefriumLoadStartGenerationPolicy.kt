package com.nova.browser.engine

import java.util.concurrent.atomic.AtomicLong

/** Result of assigning a document generation to a Cefrium load-start callback. */
internal data class CefriumLoadStartGenerationDecision(
    val generation: Long,
    val markPageUrlAmbiguous: Boolean
)

/** Keeps generation changes in one testable place for reserved and unreserved load starts. */
internal object CefriumLoadStartGenerationPolicy {
    fun resolve(
        start: PendingNavigationStart,
        counter: AtomicLong,
        hasSeenDocumentUrl: Boolean
    ): CefriumLoadStartGenerationDecision? {
        val startKind = when (start) {
            is PendingNavigationStart.Matched -> 0
            PendingNavigationStart.Stale -> 1
            PendingNavigationStart.Missing -> 2
        }
        val fallbackAction = when (start) {
            is PendingNavigationStart.Matched -> 1
            PendingNavigationStart.Stale -> 0
            PendingNavigationStart.Missing -> if (hasSeenDocumentUrl) 3 else 2
        }
        val bloodAction = BloodPolicyRuntime.intOrNull {
            BloodPolicyNative.nativeCefriumLoadStartAction(startKind, hasSeenDocumentUrl)
        }?.takeIf { it in 0..3 }
        // A valid Blood result is authoritative. The Kotlin implementation is
        // retained for unsupported ABIs, missing symbols, linkage failures, and
        // invalid enum values; parity is covered by the native instrumentation tests.
        val action = bloodAction ?: fallbackAction
        return when (action) {
            0 -> null
            1 -> {
                val matched = start as? PendingNavigationStart.Matched ?: return null
                CefriumLoadStartGenerationDecision(matched.generation, false)
            }
            2 -> CefriumLoadStartGenerationDecision(counter.incrementAndGet(), false)
            3 -> CefriumLoadStartGenerationDecision(counter.incrementAndGet(), true)
            else -> null
        }
    }
}
