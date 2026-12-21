package com.nova.browser.engine

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Per-document resource accounting shared by Cefrium callbacks. */
internal class CefriumPageResourceAccounting {
    @Volatile var currentPageUrl: String = ""
    val currentPageBytes = AtomicLong(0L)
    val currentPageBlockedRequests = AtomicInteger(0)
    val resourceOwners = ConcurrentHashMap<String, String>()

    fun beginNavigation(url: String) {
        currentPageUrl = url.substringBefore('#')
        resourceOwners.clear()
        currentPageBytes.set(0L)
        currentPageBlockedRequests.set(0)
    }
}
