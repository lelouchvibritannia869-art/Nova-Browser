package com.nova.browser.ai

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Tracks stale-response generations and in-flight assistant requests per tab. */
internal object AiConversationGenerationRegistry {
    private val generations = ConcurrentHashMap<String, AtomicLong>()
    val inFlightTabs: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun generation(tabId: String): Long = generations.computeIfAbsent(tabId) { AtomicLong(0L) }.get()

    fun invalidate(tabId: String): Long = generations.computeIfAbsent(tabId) { AtomicLong(0L) }.incrementAndGet()
}
