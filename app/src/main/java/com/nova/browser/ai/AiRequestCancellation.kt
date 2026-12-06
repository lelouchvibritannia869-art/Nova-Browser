package com.nova.browser.ai

import java.io.IOException
import java.net.HttpURLConnection
import java.util.concurrent.atomic.AtomicReference
import okhttp3.Call

/** Cancels the active provider HTTP request and prevents a cancelled result from being used. */
class AiRequestCancellation {
    private val connection = AtomicReference<HttpURLConnection?>(null)
    private val call = AtomicReference<Call?>(null)
    @Volatile private var cancelled = false

    val isCancelled: Boolean get() = cancelled

    fun attach(value: HttpURLConnection) {
        if (cancelled) {
            value.disconnect()
            throw IOException("AI request cancelled")
        }
        connection.set(value)
        if (cancelled && connection.compareAndSet(value, null)) {
            value.disconnect()
            throw IOException("AI request cancelled")
        }
    }

    fun attach(value: Call) {
        if (cancelled) {
            value.cancel()
            throw IOException("AI request cancelled")
        }
        call.set(value)
        if (cancelled && call.compareAndSet(value, null)) {
            value.cancel()
            throw IOException("AI request cancelled")
        }
    }

    fun cancel() {
        cancelled = true
        connection.getAndSet(null)?.disconnect()
        call.getAndSet(null)?.cancel()
    }

    fun detach(value: HttpURLConnection) { connection.compareAndSet(value, null) }
    fun detach(value: Call) { call.compareAndSet(value, null) }

    fun throwIfCancelled() {
        if (cancelled || Thread.currentThread().isInterrupted) throw IOException("AI request cancelled")
    }
}
