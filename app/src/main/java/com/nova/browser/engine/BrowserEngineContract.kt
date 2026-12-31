package com.nova.browser.engine

import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean

/** Structured failure information shared by all browser engines. */
enum class BrowserEngineErrorKind { NETWORK, POLICY, CERTIFICATE, PROCESS, CANCELLED, UNKNOWN }

data class BrowserEngineError(
    val kind: BrowserEngineErrorKind,
    val url: String?,
    val message: String,
    val retryable: Boolean = false
)

data class BrowserEngineCapabilities(
    val stopLoading: Boolean,
    val desktopMode: Boolean,
    val findInPage: Boolean,
    val pageText: Boolean,
    val pageActions: Boolean,
    val downloads: Boolean,
    val sitePermissions: Boolean,
    val stateObservation: Boolean = false,
    val structuredErrors: Boolean = false
)

data class BrowserEngineState(
    val engine: EngineType,
    val url: String? = null,
    val title: String = "",
    val isLoading: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val documentGeneration: Long = 0L,
    val error: BrowserEngineError? = null,
    val isClosed: Boolean = false
)

fun interface BrowserEngineObserver {
    fun onStateChanged(state: BrowserEngineState)
}

/** Thread-safe state reducer. Closed engines reject all late native callbacks. */
internal class BrowserEngineStateHub(engine: EngineType) {
    private val lock = Any()
    private val observers = CopyOnWriteArraySet<BrowserEngineObserver>()
    @Volatile private var current = BrowserEngineState(engine)
    val snapshot: BrowserEngineState get() = current

    fun observe(observer: BrowserEngineObserver): AutoCloseable {
        observers.add(observer)
        runCatching { observer.onStateChanged(current) }
        return AutoCloseable { observers.remove(observer) }
    }

    fun urlChanged(url: String) = update { old ->
        if (old.isClosed || url.isBlank()) old else old.copy(url = url)
    }

    fun navigationStarted(url: String) = update { old ->
        if (old.isClosed || url.isBlank()) old
        else if (old.isLoading && old.url == url) old
        else old.copy(url = url, isLoading = true, error = null, documentGeneration = old.documentGeneration + 1L)
    }

    fun navigationFinished(url: String?) = update { old ->
        val completedUrl = url?.takeIf(String::isNotBlank)
        if (old.isClosed || (old.isLoading && completedUrl != null && old.url != completedUrl)) old
        else old.copy(url = completedUrl ?: old.url, isLoading = false, error = null)
    }

    fun navigationFailed(url: String?, error: BrowserEngineError) = update { old ->
        val failedUrl = url?.takeIf(String::isNotBlank)
        if (old.isClosed || (old.isLoading && failedUrl != null && old.url != failedUrl)) old
        else old.copy(url = failedUrl ?: old.url, isLoading = false, error = error)
    }

    fun titleChanged(title: String) = update { old ->
        if (old.isClosed || title.isBlank()) old else old.copy(title = title.take(512))
    }

    fun historyChanged(canGoBack: Boolean, canGoForward: Boolean) = update { old ->
        if (old.isClosed) old else old.copy(canGoBack = canGoBack, canGoForward = canGoForward)
    }

    fun close() = update { old -> old.copy(isLoading = false, isClosed = true) }

    private inline fun update(transform: (BrowserEngineState) -> BrowserEngineState) {
        val next = synchronized(lock) {
            val changed = transform(current)
            if (changed == current) return
            current = changed
            changed
        }
        observers.forEach { observer -> runCatching { observer.onStateChanged(next) } }
    }
}

/** Idempotent cancellation handle for asynchronous engine work. */
class BrowserEngineOperation internal constructor(private val cancelAction: () -> Boolean) {
    private val cancelled = AtomicBoolean(false)
    fun cancel(): Boolean = cancelled.compareAndSet(false, true) && runCatching(cancelAction).getOrDefault(false)
    val isCancelled: Boolean get() = cancelled.get()
}
