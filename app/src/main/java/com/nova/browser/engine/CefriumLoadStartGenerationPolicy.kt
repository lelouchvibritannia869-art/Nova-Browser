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
    ): CefriumLoadStartGenerationDecision? = when (start) {
        is PendingNavigationStart.Matched -> CefriumLoadStartGenerationDecision(
            generation = start.generation,
            markPageUrlAmbiguous = false
        )
        PendingNavigationStart.Stale -> null
        PendingNavigationStart.Missing -> CefriumLoadStartGenerationDecision(
            generation = counter.incrementAndGet(),
            markPageUrlAmbiguous = hasSeenDocumentUrl
        )
    }
}
