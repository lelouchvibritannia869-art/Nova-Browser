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
    fun registerTab(mode: TabMode) {
        if (mode == TabMode.NORMAL) return
        check(initialized) { "EphemeralContextRegistry must be acquired before creating private tabs" }
        tabCounts[mode] = (tabCounts[mode] ?: 0) + 1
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
    fun releaseOwner(context: Context) {
        if (ownerCount > 0) ownerCount--
        if (ownerCount > 0) return
        if (!initialized) return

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
        attemptPendingCleanup(context)
        if (mode == TabMode.PRIVATE) privateId = newId("private") else guestId = newId("guest")
        persistActive(context)
    }

    private fun attemptPendingCleanup(context: Context) {
        val prefs = prefs(context)
        val pending = LinkedHashSet<String>(prefs.getStringSet(KEY_PENDING, emptySet()).orEmpty())
        if (pending.isEmpty()) return
        val storage = runCatching {
            GeckoRuntime.getDefault(context.applicationContext).getStorageController()
        }.getOrNull() ?: return
        pending.forEach { id ->
            // GeckoView 149 exposes no completion callback/result for this void API.
            // A normal return only means dispatch; it is not proof of deletion.
            // Keep every retired ID durable and reissue cleanup on later launches.
            runCatching { storage.clearDataForSessionContext(id) }
        }
        // Deliberately do not remove IDs here. Without a completion signal there is
        // no safe condition under which the app can claim that deletion is confirmed.
        prefs.edit().putStringSet(KEY_PENDING, pending).commit()
    }

    private fun persistActive(context: Context) {
        val active = listOfNotNull(privateId, guestId).toSet()
        prefs(context).edit().putStringSet(KEY_ACTIVE, active).commit()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private fun newId(mode: String) = "nova-$mode-${UUID.randomUUID()}"
}
