package com.nova.browser.engine

/** Serializes binding-generation changes with state transitions owned by that binding. */
internal class GuestTorBindingGeneration {
    private val lock = Any()
    private var value = 0L

    fun advance(): Long = synchronized(lock) {
        value += 1L
        value
    }

    fun current(): Long = synchronized(lock) { value }

    fun isCurrent(expected: Long): Boolean = synchronized(lock) { value == expected }

    fun runIfCurrent(expected: Long, action: () -> Boolean): Boolean = synchronized(lock) {
        if (value != expected) false else action()
    }
}
