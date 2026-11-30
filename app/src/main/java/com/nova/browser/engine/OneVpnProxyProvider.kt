package com.nova.browser.engine

import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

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
    @Volatile private var activeProfileHost: String? = null
    @Volatile private var activeProfileGeneration: Long = 0L
    private val refreshRunning = AtomicBoolean(false)

    @Synchronized
    fun setActiveProfileHost(host: String?): Long {
        activeProfileHost = host?.trim()?.trimEnd('.')?.lowercase()?.takeIf { it.isNotBlank() }
        activeProfileGeneration += 1L
        return activeProfileGeneration
    }

    /** Atomically validate the owning profile generation and apply the proxy before publishing its host. */
    @Synchronized
    fun updateActiveProfileHost(previous: String?, next: String, expectedGeneration: Long, applyProxy: () -> Boolean): Long? {
        val normalizedPrevious = previous?.trim()?.trimEnd('.')?.lowercase()
        val normalizedNext = next.trim().trimEnd('.').lowercase()
        if (activeProfileGeneration != expectedGeneration || activeProfileHost != normalizedPrevious) return null
        if (!runCatching(applyProxy).getOrDefault(false)) return null
        activeProfileHost = normalizedNext
        activeProfileGeneration += 1L
        return activeProfileGeneration
    }

    @Synchronized
    fun clearActiveProfileHost(expectedGeneration: Long? = null): Boolean {
        if (expectedGeneration != null && activeProfileGeneration != expectedGeneration) return false
        activeProfileHost = null
        activeProfileGeneration += 1L
        return true
    }

    fun initialHost(): String = knownHosts.firstOrNull() ?: fallbackHosts.first()

    fun isKnownHost(host: String): Boolean {
        val normalized = host.substringBefore(':').trim().trimEnd('.').lowercase()
        return knownHosts.any { it.equals(normalized, ignoreCase = true) } ||
            fallbackHosts.any { it.equals(normalized, ignoreCase = true) } ||
            activeProfileHost.equals(normalized, ignoreCase = true)
    }

    /** Refresh hostnames off the UI thread; only official free-node domains are accepted. */
    fun refreshHosts(onUpdated: (String) -> Unit) {
        if (!refreshRunning.compareAndSet(false, true)) return
        Thread({
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(SERVERS_URL).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 5_000
                    readTimeout = 5_000
                    setRequestProperty("Accept", "application/json")
                }
                if (connection.responseCode !in 200..299) return@Thread
                val payload = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val serverArray = JSONObject(payload).optJSONObject(REGION_CODE)?.optJSONArray("hosts")
                    ?: return@Thread
                val discovered = buildList {
                    for (index in 0 until serverArray.length()) {
                        val host = serverArray.optJSONObject(index)?.optString("hostname").orEmpty()
                            .trim().trimEnd('.').lowercase()
                        if (host.isNotBlank() && allowedSuffixes.any { host.endsWith(it) }) add(host)
                    }
                }.distinct()
                if (discovered.isNotEmpty()) {
                    knownHosts = discovered
                    onUpdated(discovered.first())
                }
            } catch (error: Exception) {
                Log.w(TAG, "Could not refresh 1VPN free proxy nodes; keeping the official fallback list", error)
            } finally {
                connection?.disconnect()
                refreshRunning.set(false)
            }
        }, "nova-1vpn-discovery").apply { isDaemon = true; start() }
    }
}
