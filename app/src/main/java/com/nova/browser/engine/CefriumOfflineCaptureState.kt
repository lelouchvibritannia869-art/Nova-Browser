package com.nova.browser.engine

import com.nova.browser.data.OfflineCapturedResource
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

internal class CefriumOfflineCaptureState(initialUrl: String, val title: String) {
    @Volatile var targetUrl: String = initialUrl
    @Volatile var mainFrameSucceeded: Boolean = false
    @Volatile var overflow: Boolean = false
    val owners = ConcurrentHashMap<String, String>()
    val buffers = ConcurrentHashMap<String, ByteArrayOutputStream>()
    val resources = ConcurrentHashMap<String, OfflineCapturedResource>()
    val failedResources = AtomicInteger(0)
    val blockedResources = AtomicInteger(0)
    val bufferedBytes = AtomicLong(0L)
    @Volatile var lazyResourcesTriggered: Boolean = false

    private val ownerLock = Any()
    private val captureLock = Any()

    /** Reserve payload bytes before allocating or buffering a response chunk. */
    fun reserveBytes(size: Long): Boolean = synchronized(captureLock) {
        if (overflow || size <= 0L) return@synchronized false
        val current = bufferedBytes.get()
        if (size > MAX_CAPTURE_BYTES - current) {
            markOverflowLocked()
            return@synchronized false
        }
        bufferedBytes.set(current + size)
        true
    }

    private fun markOverflowLocked() {
        overflow = true
        buffers.clear()
        resources.clear()
        bufferedBytes.set(0L)
    }

    fun registerOwner(url: String, owner: String): Boolean = synchronized(ownerLock) {
        val normalizedUrl = url.substringBefore('#')
        if (overflow || normalizedUrl.isBlank()) return@synchronized false
        if (owners.containsKey(normalizedUrl)) {
            owners[normalizedUrl] = owner
            return@synchronized true
        }
        if (owners.size >= MAX_RESOURCE_OWNERS) {
            synchronized(captureLock) { markOverflowLocked() }
            failedResources.incrementAndGet()
            return@synchronized false
        }
        owners[normalizedUrl] = owner
        true
    }

    companion object {
        const val MAX_RESOURCE_OWNERS = 2_048
        const val MAX_CAPTURE_BYTES = 16L * 1024L * 1024L
    }
}
