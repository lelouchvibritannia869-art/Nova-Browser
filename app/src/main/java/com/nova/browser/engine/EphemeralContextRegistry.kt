package com.nova.browser.engine

import android.content.Context
import org.mozilla.geckoview.GeckoRuntime
import java.util.UUID

/**
 * Owns the process-wide Private and Guest storage contexts.
 * Context IDs survive process death only as cleanup handles, never as tab or URL data.
 */
object EphemeralContextRegistry {
    private const val PREFS_NAME = "nova_ephemeral_contexts"
    private const val KEY_ACTIVE = "active_context_ids"
    private const val KEY_PENDING = "pending_cleanup_context_ids"

    private var initialized = false
    private var ownerCount = 0
    private var privateId: String? = null
    private var guestId: String? = null
    private val tabCounts = mutableMapOf<TabMode, Int>()
    private data class FailedSession(val engine: BrowserEngine, val mode: TabMode)
    private val failedSessions = mutableListOf<FailedSession>()

    @Synchronized
    fun acquire(context: Context) {
        if (!initialized) {
            val prefs = prefs(context)
            val stale = LinkedHashSet<String>().apply {
                addAll(prefs.getStringSet(KEY_ACTIVE, emptySet()).orEmpty())
                addAll(prefs.getStringSet(KEY_PENDING, emptySet()).orEmpty())
            }
            // Persist cleanup intent before calling GeckoView, so a process death during
            // cleanup leaves the IDs available for another attempt on the next launch.
            prefs.edit().putStringSet(KEY_PENDING, stale).remove(KEY_ACTIVE).commit()
            attemptPendingCleanup(context)
            privateId = newId("private")
            guestId = newId("guest")
            tabCounts.clear()
            initialized = true
            persistActive(context)
            if (failedSessions.isNotEmpty()) retryFailedSessions(context)
        } else if (ownerCount == 0 && failedSessions.isNotEmpty()) {
            retryFailedSessions(context)
        }
        ownerCount++
    }

    @Synchronized
    fun contextId(mode: TabMode): String? = when (mode) {
        TabMode.NORMAL -> null
        TabMode.PRIVATE -> privateId
        TabMode.GUEST -> guestId
    }

    @Synchronized
    fun registerTab(mode: TabMode): Boolean {
        if (mode == TabMode.NORMAL) return true
        check(initialized) { "EphemeralContextRegistry must be acquired before creating private tabs" }
        // Never reuse a context while an older session of that mode may still be alive.
        if (failedSessions.any { it.mode == mode }) return false
        tabCounts[mode] = (tabCounts[mode] ?: 0) + 1
        return true
    }

    @Synchronized
    fun unregisterTab(context: Context, mode: TabMode) {
        if (mode == TabMode.NORMAL) return
        val count = tabCounts[mode] ?: return
        if (count > 1) {
            tabCounts[mode] = count - 1
            return
        }
        tabCounts.remove(mode)
        rotateAndClearContext(context, mode)
    }

    @Synchronized
    fun retainFailedSession(engine: BrowserEngine, mode: TabMode) {
        if (failedSessions.none { it.engine === engine }) failedSessions += FailedSession(engine, mode)
    }

    @Synchronized
    fun releaseOwner(context: Context) {
        if (ownerCount > 0) ownerCount--
        if (ownerCount > 0) return
        if (!initialized) return
        // A failed close may leave a GeckoSession alive. Keep its context ID and
        // tab count until a later Activity can successfully close that session.
        if (failedSessions.isNotEmpty() || tabCounts.values.any { it > 0 }) {
            persistActive(context)
            return
        }

        val pending = LinkedHashSet<String>().apply {
            addAll(prefs(context).getStringSet(KEY_PENDING, emptySet()).orEmpty())
            privateId?.let(::add)
            guestId?.let(::add)
        }
        prefs(context).edit().putStringSet(KEY_PENDING, pending).remove(KEY_ACTIVE).commit()
        attemptPendingCleanup(context)
        privateId = null
        guestId = null
        tabCounts.clear()
        initialized = false
    }

    private fun rotateAndClearContext(context: Context, mode: TabMode) {
        val oldId = contextId(mode) ?: return
        val pending = LinkedHashSet<String>().apply {
            addAll(prefs(context).getStringSet(KEY_PENDING, emptySet()).orEmpty())
            add(oldId)
        }
        // Store the old ID before asking GeckoView to clear it. If the call throws or
        // the process stops before it returns, the next launch retries the pending ID.
        prefs(context).edit().putStringSet(KEY_PENDING, pending).commit()
        // A tab close retires exactly one context. Replaying the entire historical
        // journal for every close made cleanup cost grow with the number of old IDs.
        // The complete journal is still retried once at the next process launch.
        if (attemptCleanup(context, oldId)) {
            val remaining = LinkedHashSet<String>(prefs(context).getStringSet(KEY_PENDING, emptySet()).orEmpty())
            remaining.remove(oldId)
            prefs(context).edit().putStringSet(KEY_PENDING, remaining).commit()
        }
        if (mode == TabMode.PRIVATE) privateId = newId("private") else guestId = newId("guest")
        persistActive(context)
    }

    private fun retryFailedSessions(context: Context) {
        val iterator = failedSessions.iterator()
        while (iterator.hasNext()) {
            val failed = iterator.next()
            runCatching { failed.engine.setActive(false) }
            if (runCatching { failed.engine.close() }.isSuccess) {
                iterator.remove()
                if (failed.mode != TabMode.NORMAL) unregisterTab(context, failed.mode)
            }
        }
    }

    private fun attemptPendingCleanup(context: Context) {
        val pending = LinkedHashSet<String>(prefs(context).getStringSet(KEY_PENDING, emptySet()).orEmpty())
        val dispatched = attemptCleanup(context, pending)
        if (dispatched.isNotEmpty()) {
            // The API has no completion signal, so this records successful dispatch,
            // not proof of secure erasure. Retain only IDs whose dispatch failed; this
            // prevents a completed cleanup request from starting Gecko on every later
            // Cefrium-only launch.
            val remaining = pending - dispatched
            prefs(context).edit().putStringSet(KEY_PENDING, remaining).commit()
        }
    }

    private fun attemptCleanup(context: Context, contextId: String): Boolean =
        contextId in attemptCleanup(context, setOf(contextId))

    private fun attemptCleanup(context: Context, contextIds: Set<String>): Set<String> {
        if (contextIds.isEmpty()) return emptySet()
        val storage = runCatching {
            GeckoRuntime.getDefault(context.applicationContext).getStorageController()
        }.getOrNull() ?: return emptySet()
        return contextIds.filterTo(LinkedHashSet()) { id ->
            // GeckoView exposes no completion callback/result for this void API.
            // A normal return means dispatch only; it is not proof of deletion.
            runCatching { storage.clearDataForSessionContext(id); true }.getOrDefault(false)
        }
    }

    private fun persistActive(context: Context) {
        val active = listOfNotNull(privateId, guestId).toSet()
        prefs(context).edit().putStringSet(KEY_ACTIVE, active).commit()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private fun newId(mode: String) = "nova-$mode-${UUID.randomUUID()}"
}
