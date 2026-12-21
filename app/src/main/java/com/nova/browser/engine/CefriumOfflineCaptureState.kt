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
}