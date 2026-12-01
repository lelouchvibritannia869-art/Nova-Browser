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
    private data class ActiveProfileHost(val host: String, val generation: Long)
    private val activeProfileHosts = mutableMapOf<String, ActiveProfileHost>()
    private var activeProfileGeneration: Long = 0L
    private val refreshLock = Any()
    private val refreshCallbacks = mutableListOf<(String) -> Unit>()
    private var refreshRunning = false

    @Synchronized
    fun setActiveProfileHost(engineId: String, host: String?): Long {
        require(engineId.isNotBlank())
        val normalized = host?.trim()?.trimEnd('.')?.lowercase()?.takeIf { it.isNotBlank() }
        activeProfileGeneration += 1L
        if (normalized == null) activeProfileHosts.remove(engineId)
        else activeProfileHosts[engineId] = ActiveProfileHost(normalized, activeProfileGeneration)
        return activeProfileGeneration
    }

    /** Validate and update only the owning live engine; other engines retain their own trusted hosts. */
    @Synchronized
    fun updateActiveProfileHost(engineId: String, previous: String?, next: String, expectedGeneration: Long, applyProxy: () -> Boolean): Long? {
        val current = activeProfileHosts[engineId] ?: return null
        val normalizedPrevious = previous?.trim()?.trimEnd('.')?.lowercase()
        val normalizedNext = next.trim().trimEnd('.').lowercase()
        if (current.generation != expectedGeneration || current.host != normalizedPrevious) return null
        if (!runCatching(applyProxy).getOrDefault(false)) return null
        activeProfileGeneration += 1L
        activeProfileHosts[engineId] = ActiveProfileHost(normalizedNext, activeProfileGeneration)
        return activeProfileGeneration
    }

    @Synchronized
    fun clearActiveProfileHost(engineId: String, expectedGeneration: Long? = null): Boolean {
        val current = activeProfileHosts[engineId] ?: return true
        if (expectedGeneration != null && current.generation != expectedGeneration) return false
        activeProfileHosts.remove(engineId)
        return true
    }

    fun initialHost(): String = knownHosts.firstOrNull() ?: fallbackHosts.first()

    @Synchronized
    fun isKnownHost(host: String): Boolean {
        val normalized = host.substringBefore(':').trim().trimEnd('.').lowercase()
        return knownHosts.any { it.equals(normalized, ignoreCase = true) } ||
            fallbackHosts.any { it.equals(normalized, ignoreCase = true) } ||
            activeProfileHosts.values.any { it.host.equals(normalized, ignoreCase = true) }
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
