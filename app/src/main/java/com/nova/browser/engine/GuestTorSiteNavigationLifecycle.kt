package com.nova.browser.engine

import java.net.URI
import java.util.ArrayDeque

/**
 * Correlates GeckoView's navigation callbacks with relay identity transactions.
 * GeckoView 149 exposes URI, triggerUri and isRedirect in LoadRequest, URL in onPageStart,
 * and only a success flag in onPageStop; it does not expose a navigation ID.
 * We therefore keep a synchronized FIFO of started documents. A stop can only
 * complete the oldest document that actually received onPageStart. URI-bearing
 * error/download callbacks match exact normalized URLs, never eTLD+1, so a stale
 * callback cannot retire a newer navigation to the same site.
 */
internal class GuestTorSiteNavigationLifecycle(
    private val begin: (String, Boolean) -> GuestTorNavigationStart,
    private val commit: (Long?) -> Boolean,
    private val cancel: (Long?) -> Boolean,
) {
    private data class Attempt(
        var token: Long?,
        val uris: MutableSet<String>,
        var pageStarted: Boolean = false,
        var terminal: Boolean = false,
    )

    private val lock = Any()
    private val attempts = ArrayDeque<Attempt>()
    private var current: Attempt? = null

    fun onLoadRequest(uri: String, isRedirect: Boolean, triggerUri: String? = null): Boolean = synchronized(lock) {
        val normalizedTrigger = triggerUri?.let(::normalize)
        val redirectTarget = if (isRedirect && normalizedTrigger != null) {
            current?.takeIf { normalizedTrigger in it.uris }
        } else {
            null
        }
        val result = begin(uri, redirectTarget != null)
        if (!result.allowed) return@synchronized false
        if (redirectTarget != null) {
            redirectTarget.token = result.token ?: redirectTarget.token
            redirectTarget.uris += normalize(uri)
            if (redirectTarget.token != null && !attempts.contains(redirectTarget)) {
                while (attempts.size >= MAX_TRACKED_NAVIGATIONS) {
                    attempts.removeFirst().let { stale -> if (!stale.terminal) cancel(stale.token) }
                }
                attempts.addLast(redirectTarget)
            }
        } else {
            // about:blank may inherit the relay's still-pending navigation token.
            // Reuse that unstarted attempt rather than cancelling the very token
            // returned for the replacement load.
            val reusableAttempt = result.token?.let { token ->
                attempts.firstOrNull { it.token == token && !it.pageStarted && !it.terminal }
            }
            // A new independent navigation supersedes older attempts that never
            // reached onPageStart, except the exact pending transaction it reuses.
            attempts.filterNot { it.pageStarted || it === reusableAttempt }.toList().forEach { stale ->
                attempts.remove(stale)
                if (!stale.terminal) cancel(stale.token)
            }
            if (reusableAttempt != null) {
                reusableAttempt.uris += normalize(uri)
                current = reusableAttempt
            } else {
                val attempt = Attempt(result.token, mutableSetOf(normalize(uri)))
                if (result.token != null) {
                    while (attempts.size >= MAX_TRACKED_NAVIGATIONS) {
                        attempts.removeFirst().let { stale -> if (!stale.terminal) cancel(stale.token) }
                    }
                    attempts.addLast(attempt)
                }
                current = attempt
            }
        }
        true
    }

    /** Location changes are informational and are never document commit signals. */
    fun onLocationChange(uri: String?) = synchronized(lock) {
        // onLocationChange is not a commit signal. Only a URI already observed
        // through onLoadRequest (including isRedirect callbacks) is associated.
        val normalized = uri?.let(::normalize) ?: return@synchronized
        if (current?.uris?.contains(normalized) != true) return@synchronized
    }

    fun onPageStart(uri: String) = synchronized(lock) {
        val normalized = normalize(uri)
        val attempt = attempts.firstOrNull { !it.pageStarted && normalized in it.uris } ?: return@synchronized
        attempt.pageStarted = true
    }

    /** A successful stop is the first callback in this delegate that means the
     * replacement document has finished loading; earlier location/start callbacks
     * deliberately leave the transaction pending. */
    fun onPageStop(success: Boolean): Boolean = synchronized(lock) {
        val attempt = attempts.firstOrNull { it.pageStarted } ?: return@synchronized false
        attempts.remove(attempt)
        if (current === attempt) current = null
        if (attempt.terminal) return@synchronized false
        if (success) commit(attempt.token) else cancel(attempt.token)
    }

    fun onLoadError(uri: String?): Boolean = finishMatching(uri)

    fun onDownload(uri: String?): Boolean = finishMatching(uri)

    private fun finishMatching(uri: String?): Boolean = synchronized(lock) {
        val normalized = uri?.let(::normalize) ?: return@synchronized false
        val attempt = attempts.firstOrNull { normalized in it.uris } ?: return@synchronized false
        if (current === attempt) current = null
        if (attempt.pageStarted) {
            if (attempt.terminal) return@synchronized false
            attempt.terminal = true
            cancel(attempt.token)
        } else {
            attempts.remove(attempt)
            cancel(attempt.token)
        }
    }

    fun cancelAll() = synchronized(lock) {
        attempts.filterNot { it.terminal }.forEach { cancel(it.token) }
        attempts.clear()
        current = null
    }

    internal fun pendingCountForTests(): Int = synchronized(lock) { attempts.size }

    private companion object {
        const val MAX_TRACKED_NAVIGATIONS = 16
    }

    private fun normalize(value: String): String = runCatching {
        val withoutFragment = value.substringBefore('#')
        URI(withoutFragment).normalize().toASCIIString()
    }.getOrDefault(value.substringBefore('#'))
}
