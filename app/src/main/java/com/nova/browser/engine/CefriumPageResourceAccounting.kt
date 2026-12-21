package com.nova.browser.engine

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Per-document resource accounting shared by asynchronous Cefrium callbacks. */
internal class CefriumPageResourceAccounting {
    private data class ResourceOwner(val owner: String, val generation: Long)

    private val lock = Any()
    private val resourceOwners = mutableMapOf<String, ResourceOwner>()
    private val ambiguousResourceUrls = mutableSetOf<String>()
    private var trackingDisabled = false

    @Volatile
    var currentPageUrl: String = ""
        private set

    @Volatile
    var currentGeneration: Long = 0L
        private set

    val currentPageBytes = AtomicLong(0L)
    val currentPageBlockedRequests = AtomicInteger(0)

    fun beginNavigation(url: String, generation: Long) = synchronized(lock) {
        if (generation != currentGeneration) {
            currentPageBytes.set(0L)
            currentPageBlockedRequests.set(0)
        }
        currentGeneration = generation
        currentPageUrl = url.substringBefore('#')
    }

    /** Rejects stale, duplicate or cross-generation ambiguous requests rather than misattributing them. */
    fun registerResource(url: String, owner: String, generation: Long): Boolean = synchronized(lock) {
        val normalizedUrl = url.substringBefore('#')
        val normalizedOwner = owner.substringBefore('#')
        if (trackingDisabled || normalizedUrl.isBlank() || normalizedOwner.isBlank() ||
            generation != currentGeneration || normalizedOwner != currentPageUrl ||
            normalizedUrl in ambiguousResourceUrls
        ) return@synchronized false
        if (normalizedUrl !in resourceOwners && resourceOwners.size >= MAX_PENDING_RESOURCE_OWNERS) {
            return@synchronized false
        }

        val existing = resourceOwners[normalizedUrl]
        if (existing == null) {
            resourceOwners[normalizedUrl] = ResourceOwner(normalizedOwner, generation)
            true
        } else {
            if (existing.generation != generation || existing.owner != normalizedOwner) {
                resourceOwners.remove(normalizedUrl)
                markAmbiguous(normalizedUrl)
            }
            false
        }
    }

    /** Redirects retain the original document generation and page owner. */
    fun redirectResource(oldUrl: String, newUrl: String) = synchronized(lock) {
        val old = oldUrl.substringBefore('#')
        val new = newUrl.substringBefore('#')
        if (trackingDisabled || old.isBlank() || new.isBlank()) return@synchronized
        if (old in ambiguousResourceUrls) {
            markAmbiguous(new)
            return@synchronized
        }
        val entry = resourceOwners.remove(old) ?: return@synchronized
        if (new in ambiguousResourceUrls) return@synchronized
        val redirected = entry.copy(owner = if (entry.owner == old) new else entry.owner)
        val existing = resourceOwners[new]
        if (existing == null) {
            if (resourceOwners.size < MAX_PENDING_RESOURCE_OWNERS) resourceOwners[new] = redirected
        } else if (existing.generation != redirected.generation || existing.owner != redirected.owner) {
            resourceOwners.remove(new)
            markAmbiguous(new)
        }
    }

    fun completeResource(url: String, receivedBytes: Long): Boolean = synchronized(lock) {
        val normalizedUrl = url.substringBefore('#')
        if (trackingDisabled || normalizedUrl in ambiguousResourceUrls) return@synchronized false
        val owner = resourceOwners.remove(normalizedUrl) ?: return@synchronized false
        if (owner.generation != currentGeneration || owner.owner != currentPageUrl) return@synchronized false
        currentPageBytes.addAndGet(receivedBytes.coerceAtLeast(0L))
        true
    }

    fun recordBlockedRequest(owner: String, generation: Long): Boolean = synchronized(lock) {
        if (trackingDisabled || generation != currentGeneration || owner.substringBefore('#') != currentPageUrl) {
            return@synchronized false
        }
        currentPageBlockedRequests.incrementAndGet()
        true
    }

    fun clear() = synchronized(lock) {
        resourceOwners.clear()
        ambiguousResourceUrls.clear()
        trackingDisabled = false
        currentPageUrl = ""
        currentGeneration += 1L
        currentPageBytes.set(0L)
        currentPageBlockedRequests.set(0)
    }

    private fun markAmbiguous(url: String) {
        if (url.isBlank()) return
        if (ambiguousResourceUrls.size >= MAX_AMBIGUOUS_RESOURCE_URLS) {
            trackingDisabled = true
            resourceOwners.clear()
            ambiguousResourceUrls.clear()
        } else {
            ambiguousResourceUrls.add(url)
        }
    }

    private companion object {
        const val MAX_PENDING_RESOURCE_OWNERS = 2_048
        const val MAX_AMBIGUOUS_RESOURCE_URLS = 4_096
    }
}
