package com.nova.browser.engine

import java.util.LinkedHashMap

internal sealed class PendingNavigationStart {
    data class Matched(val generation: Long) : PendingNavigationStart()
    object Stale : PendingNavigationStart()
    object Missing : PendingNavigationStart()
}

/** Matches asynchronous load-start callbacks to the navigation URL that reserved their generation. */
internal sealed interface PendingNavigationRequestResolution {
    data class Matched(val generation: Long) : PendingNavigationRequestResolution
    data object PreviouslySeen : PendingNavigationRequestResolution
    data object New : PendingNavigationRequestResolution
}

internal class CefriumPendingNavigationTracker(private val maxPendingNavigations: Int = 32) {
    private val lock = Any()
    private val pending = LinkedHashMap<String, Long>()

    fun reserve(url: String, generation: Long) = synchronized(lock) {
        val normalizedUrl = url.substringBefore('#')
        if (normalizedUrl.isBlank()) return@synchronized
        pending.remove(normalizedUrl)
        pending[normalizedUrl] = generation
        while (pending.size > maxPendingNavigations.coerceAtLeast(1)) {
            pending.remove(pending.keys.first())
        }
    }

    fun generationFor(url: String): Long? = synchronized(lock) {
        pending[url.substringBefore('#')]
    }

    fun resolveRequest(url: String, hasSeenDocumentUrl: Boolean): PendingNavigationRequestResolution =
        synchronized(lock) {
            val generation = pending[url.substringBefore('#')]
            when {
                generation != null -> PendingNavigationRequestResolution.Matched(generation)
                hasSeenDocumentUrl -> PendingNavigationRequestResolution.PreviouslySeen
                else -> PendingNavigationRequestResolution.New
            }
        }

    fun consumeLoadStart(url: String, latestGeneration: Long): PendingNavigationStart = synchronized(lock) {
        val generation = pending.remove(url.substringBefore('#'))
            ?: return@synchronized PendingNavigationStart.Missing
        if (generation == latestGeneration) {
            PendingNavigationStart.Matched(generation)
        } else {
            PendingNavigationStart.Stale
        }
    }

    fun redirect(oldUrl: String, newUrl: String) = synchronized(lock) {
        val old = oldUrl.substringBefore('#')
        val new = newUrl.substringBefore('#')
        val generation = pending.remove(old) ?: return@synchronized
        val existing = pending[new]
        if (existing == null || existing < generation) {
            pending.remove(new)
            pending[new] = generation
        }
    }

    fun remove(url: String) = synchronized(lock) {
        pending.remove(url.substringBefore('#'))
    }

    fun clear() = synchronized(lock) { pending.clear() }
}
