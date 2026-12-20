package com.nova.browser.ui

/** Reads the current value on every call instead of retaining a stale snapshot. */
internal class CurrentValueProvider<T>(private val source: () -> T) {
    fun current(): T = source()
}
