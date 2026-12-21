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

    fun registerOwner(url: String, owner: String): Boolean = synchronized(ownerLock) {
        val normalizedUrl = url.substringBefore('#')
        if (overflow || normalizedUrl.isBlank()) return@synchronized false
        if (owners.containsKey(normalizedUrl)) {
            owners[normalizedUrl] = owner
            return@synchronized true
        }
        if (owners.size >= MAX_RESOURCE_OWNERS) {
            overflow = true
            failedResources.incrementAndGet()
            return@synchronized false
        }
        owners[normalizedUrl] = owner
        true
    }

    companion object {
        const val MAX_RESOURCE_OWNERS = 2_048
    }
}
