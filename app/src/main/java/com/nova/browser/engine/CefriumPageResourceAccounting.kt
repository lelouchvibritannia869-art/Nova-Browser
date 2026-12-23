package com.nova.browser.engine

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Snapshot of Cefrium's measured per-page network accounting. */
data class CefriumPageDataUsage(
    val bytesReceived: Long,
    val blockedRequests: Int,
    val isAvailable: Boolean
)

/** Per-document resource accounting shared by asynchronous Cefrium callbacks. */
internal class CefriumPageResourceAccounting {
    private data class ResourceOwner(val owner: String, val generation: Long, val isMainFrame: Boolean)

    private val lock = Any()
    private val resourceOwners = mutableMapOf<String, ResourceOwner>()
    private val ambiguousResourceUrls = mutableSetOf<String>()
    private val seenDocumentUrls = mutableSetOf<String>()
    private val ambiguousPageUrls = mutableSetOf<String>()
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
        val normalizedUrl = url.substringBefore('#')
        val documentChanged = generation != currentGeneration || normalizedUrl != currentPageUrl
        if (normalizedUrl in seenDocumentUrls && documentChanged) {
            markPageAmbiguous(normalizedUrl)
        }
        if (normalizedUrl !in seenDocumentUrls) {
            if (seenDocumentUrls.size >= MAX_SEEN_DOCUMENT_URLS) {
                // Never evict document identities: a delayed callback for an old URL could then
                // be mistaken for a new document. Disable accounting rather than misattribute bytes.
                trackingDisabled = true
                resourceOwners.clear()
                ambiguousResourceUrls.clear()
            } else {
                seenDocumentUrls.add(normalizedUrl)
            }
        }
        if (documentChanged) {
            resourceOwners.filter { (_, owner) ->
                owner.generation != generation || owner.owner != normalizedUrl
            }.keys.toList().forEach(::markAmbiguous)
            currentPageBytes.set(0L)
            currentPageBlockedRequests.set(0)
        }
        currentGeneration = generation
        currentPageUrl = normalizedUrl
    }

    fun hasSeenDocumentUrl(url: String): Boolean = synchronized(lock) {
        url.substringBefore('#') in seenDocumentUrls
    }

    /** Returns unavailable rather than a misleading zero when URL-only callbacks are ambiguous. */
    fun snapshot(): CefriumPageDataUsage = synchronized(lock) {
        CefriumPageDataUsage(
            bytesReceived = currentPageBytes.get(),
            blockedRequests = currentPageBlockedRequests.get(),
            isAvailable = !trackingDisabled && currentPageUrl.isNotBlank() && currentPageUrl !in ambiguousPageUrls
        )
    }

    fun markPageUrlAmbiguous(url: String): Boolean = synchronized(lock) {
        val normalizedUrl = url.substringBefore('#')
        if (normalizedUrl.isBlank()) return@synchronized false
        markPageAmbiguous(normalizedUrl)
        if (normalizedUrl == currentPageUrl) {
            currentPageBytes.set(0L)
            currentPageBlockedRequests.set(0)
            resourceOwners.filterValues { it.owner == normalizedUrl }.keys.toList().forEach(::markAmbiguous)
            true
        } else {
            false
        }
    }

    /** Rejects stale, duplicate or cross-generation ambiguous requests rather than misattributing them. */
    fun registerResource(
        url: String,
        owner: String,
        generation: Long,
        isMainFrame: Boolean = false
    ): Boolean = synchronized(lock) {
        val normalizedUrl = url.substringBefore('#')
        val normalizedOwner = owner.substringBefore('#')
        if (trackingDisabled || normalizedUrl.isBlank() || normalizedOwner.isBlank() ||
            generation != currentGeneration || normalizedOwner != currentPageUrl ||
            normalizedOwner in ambiguousPageUrls || normalizedUrl in ambiguousResourceUrls
        ) return@synchronized false
        if (normalizedUrl !in resourceOwners && resourceOwners.size >= MAX_PENDING_RESOURCE_OWNERS) {
            markAmbiguous(normalizedUrl)
            return@synchronized false
        }

        val existing = resourceOwners[normalizedUrl]
        if (existing == null) {
            resourceOwners[normalizedUrl] = ResourceOwner(normalizedOwner, generation, isMainFrame)
            true
        } else {
            // URL-only completion callbacks cannot distinguish concurrent duplicate requests.
            // Drop both owners rather than counting just one response as the total.
            resourceOwners.remove(normalizedUrl)
            markAmbiguous(normalizedUrl)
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
        val entry = resourceOwners.remove(old)
        if (entry == null) {
            markAmbiguous(old)
            markAmbiguous(new)
            return@synchronized
        }
        if (entry.isMainFrame && (entry.generation != currentGeneration || entry.owner != currentPageUrl)) {
            markAmbiguous(old)
            markAmbiguous(new)
            return@synchronized
        }
        markAmbiguous(old)
        if (trackingDisabled) return@synchronized
        if (new in ambiguousResourceUrls) {
            resourceOwners.remove(new)
            return@synchronized
        }
        val redirected = entry.copy(owner = if (entry.isMainFrame) new else entry.owner)
        val existing = resourceOwners[new]
        if (existing == null) {
            if (resourceOwners.size < MAX_PENDING_RESOURCE_OWNERS) resourceOwners[new] = redirected
        } else {
            // A URL-only completion cannot identify which redirected request finished.
            resourceOwners.remove(new)
            markAmbiguous(new)
        }
    }

    fun completeResource(url: String, receivedBytes: Long): Boolean = synchronized(lock) {
        val normalizedUrl = url.substringBefore('#')
        if (trackingDisabled) return@synchronized false
        if (normalizedUrl in ambiguousResourceUrls) {
            resourceOwners.remove(normalizedUrl)
            return@synchronized false
        }
        val owner = resourceOwners.remove(normalizedUrl) ?: return@synchronized false
        if (owner.generation != currentGeneration || owner.owner != currentPageUrl ||
            owner.owner in ambiguousPageUrls
        ) return@synchronized false
        currentPageBytes.addAndGet(receivedBytes.coerceAtLeast(0L))
        true
    }

    fun recordBlockedRequest(owner: String, generation: Long): Boolean = synchronized(lock) {
        val normalizedOwner = owner.substringBefore('#')
        if (trackingDisabled || generation != currentGeneration || normalizedOwner != currentPageUrl ||
            normalizedOwner in ambiguousPageUrls
        ) {
            return@synchronized false
        }
        currentPageBlockedRequests.incrementAndGet()
        true
    }

    fun clear() = synchronized(lock) {
        resourceOwners.clear()
        ambiguousResourceUrls.clear()
        seenDocumentUrls.clear()
        ambiguousPageUrls.clear()
        // clear() is called during engine shutdown; stale URL-only callbacks must never reuse this instance.
        trackingDisabled = true
        currentPageUrl = ""
        currentGeneration += 1L
        currentPageBytes.set(0L)
        currentPageBlockedRequests.set(0)
    }

    private fun markPageAmbiguous(url: String) {
        if (url.isBlank() || trackingDisabled || url in ambiguousPageUrls) return
        if (ambiguousPageUrls.size >= MAX_AMBIGUOUS_PAGE_URLS) {
            trackingDisabled = true
            resourceOwners.clear()
            ambiguousResourceUrls.clear()
            ambiguousPageUrls.clear()
        } else {
            ambiguousPageUrls.add(url)
        }
    }

    private fun markAmbiguous(url: String) {
        if (url.isBlank()) return
        resourceOwners.remove(url)
        if (trackingDisabled || url in ambiguousResourceUrls) return
        if (ambiguousResourceUrls.size >= MAX_AMBIGUOUS_RESOURCE_URLS) {
            trackingDisabled = true
            resourceOwners.clear()
            ambiguousResourceUrls.clear()
            ambiguousPageUrls.clear()
        } else {
            ambiguousResourceUrls.add(url)
        }
    }

    private companion object {
        const val MAX_PENDING_RESOURCE_OWNERS = 2_048
        const val MAX_AMBIGUOUS_RESOURCE_URLS = 4_096
        const val MAX_AMBIGUOUS_PAGE_URLS = 512
        const val MAX_SEEN_DOCUMENT_URLS = 512
    }
}
