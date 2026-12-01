package com.nova.browser.engine

import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Native adapter for the public free tier of 1VPN's browser proxy.
 * The shared free-tier authentication values are published by the official
 * 1VPN browser extension; they are not user account credentials.
 */
internal object OneVpnProxyProvider {
    private const val TAG = "Nova1VPN"
    private const val SERVERS_URL = "https://1vpn.org/api/get_proxy_servers/"
    private const val REGION_CODE = "sgp"

    // Official free Singapore nodes used as a safe first-start fallback.
    private val fallbackHosts = listOf(
        "free-singapore-https-1.cloudburstcdn.com",
        "free-singapore-https-2.cloudtimecdn.com",
        "free-singapore-https-3.weathercloudapp.com",
        "free-singapore-https-4.cloudflingcdn.com"
    )
    private val allowedSuffixes = listOf(
        ".cloudburstcdn.com", ".cloudtimecdn.com", ".weathercloudapp.com",
        ".cloudflingcdn.com"
    )

    const val USERNAME = "a2epfq5ugq0u"
    const val PASSWORD = "ptkx3fqg6v7n"

    @Volatile private var knownHosts: List<String> = fallbackHosts
    private data class ActiveProfile(val host: String, val generation: Long)
    private val activeProfiles = mutableMapOf<String, ActiveProfile>()
    private val profileGenerations = mutableMapOf<String, Long>()
    private val refreshLock = Any()
    private val refreshCallbacks = mutableListOf<(String) -> Unit>()
    private var refreshRunning = false

    @Synchronized
    fun setActiveProfileHost(ownerId: String, host: String?): Long {
        val normalized = host?.trim()?.trimEnd('.')?.lowercase()?.takeIf { it.isNotBlank() }
            ?: error("A proxy host is required")
        val generation = (profileGenerations[ownerId] ?: 0L) + 1L
        profileGenerations[ownerId] = generation
        activeProfiles[ownerId] = ActiveProfile(normalized, generation)
        return generation
    }

    /** Update only the owning engine; other live engines retain their trusted hosts. */
    @Synchronized
    fun updateActiveProfileHost(ownerId: String, previous: String?, next: String, expectedGeneration: Long, applyProxy: () -> Boolean): Long? {
        val current = activeProfiles[ownerId] ?: return null
        val normalizedPrevious = previous?.trim()?.trimEnd('.')?.lowercase()
        val normalizedNext = next.trim().trimEnd('.').lowercase()
        if (current.generation != expectedGeneration || current.host != normalizedPrevious) return null
        if (!runCatching(applyProxy).getOrDefault(false)) return null
        val generation = expectedGeneration + 1L
        profileGenerations[ownerId] = generation
        activeProfiles[ownerId] = ActiveProfile(normalizedNext, generation)
        return generation
    }

    @Synchronized
    fun clearActiveProfileHost(ownerId: String, expectedGeneration: Long? = null): Boolean {
        val current = activeProfiles[ownerId] ?: return false
        if (expectedGeneration != null && current.generation != expectedGeneration) return false
        activeProfiles.remove(ownerId)
        profileGenerations[ownerId] = current.generation + 1L
        return true
    }

    fun initialHost(): String = knownHosts.firstOrNull() ?: fallbackHosts.first()

    fun isKnownHost(host: String): Boolean {
        val normalized = host.substringBefore(':').trim().trimEnd('.').lowercase()
        return knownHosts.any { it.equals(normalized, ignoreCase = true) } ||
            fallbackHosts.any { it.equals(normalized, ignoreCase = true) } ||
            synchronized(this) { activeProfiles.values.any { it.host.equals(normalized, ignoreCase = true) } }
    }

    /** Refresh hostnames off the UI thread; every engine awaiting this shared request is notified. */
    fun refreshHosts(onUpdated: (String) -> Unit) {
        val shouldStart = synchronized(refreshLock) {
            refreshCallbacks += onUpdated
            if (refreshRunning) false else { refreshRunning = true; true }
        }
        if (!shouldStart) return
        Thread({
            var connection: HttpURLConnection? = null
            var selectedHost: String? = null
            try {
                connection = (URL(SERVERS_URL).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 5_000
                    readTimeout = 5_000
                    setRequestProperty("Accept", "application/json")
                }
                if (connection.responseCode in 200..299) {
                    val payload = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val serverArray = JSONObject(payload).optJSONObject(REGION_CODE)?.optJSONArray("hosts")
                    val discovered = buildList {
                        if (serverArray != null) for (index in 0 until serverArray.length()) {
                            val host = serverArray.optJSONObject(index)?.optString("hostname").orEmpty()
                                .trim().trimEnd('.').lowercase()
                            if (host.isNotBlank() && allowedSuffixes.any { host.endsWith(it) }) add(host)
                        }
                    }.distinct()
                    if (discovered.isNotEmpty()) {
                        knownHosts = discovered
                        selectedHost = discovered.first()
                    }
                }
            } catch (error: Exception) {
                Log.w(TAG, "Could not refresh 1VPN free proxy nodes; keeping the official fallback list", error)
            } finally {
                connection?.disconnect()
                val callbacks = synchronized(refreshLock) {
                    refreshRunning = false
                    refreshCallbacks.toList().also { refreshCallbacks.clear() }
                }
                selectedHost?.let { host -> callbacks.forEach { callback -> runCatching { callback(host) } } }
            }
        }, "nova-1vpn-discovery").apply { isDaemon = true; start() }
    }
}
