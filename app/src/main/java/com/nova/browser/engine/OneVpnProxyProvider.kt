package com.nova.browser.engine

import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.Base64
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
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

    private val hostLock = Any()
    @Volatile private var activeHost: String? = fallbackHosts.first()
    @Volatile private var knownHosts: List<String> = fallbackHosts
    private val refreshRunning = AtomicBoolean(false)
    @Volatile private var lastRefreshAtMs = 0L
    private const val REFRESH_COOLDOWN_MS = 15_000L

    fun initialHost(): String = activeHost ?: knownHosts.firstOrNull() ?: fallbackHosts.first()

    fun isKnownHost(host: String): Boolean {
        val normalized = host.substringBefore(':').trim().trimEnd('.').lowercase()
        return knownHosts.any { it.equals(normalized, ignoreCase = true) }
    }

    /** Call only after the shared Cefrium profile has accepted the proxy change. */
    fun markActiveHost(host: String?, candidates: List<String>) {
        synchronized(hostLock) {
            activeHost = host
            knownHosts = (candidates + listOfNotNull(host)).distinct()
        }
    }

    /** Refresh official nodes off the UI thread; retain the current host until profile handover. */
    fun refreshHosts(onUpdated: (List<String>) -> Unit) {
        val now = System.currentTimeMillis()
        if (lastRefreshAtMs != 0L && now - lastRefreshAtMs < REFRESH_COOLDOWN_MS) return
        if (!refreshRunning.compareAndSet(false, true)) return
        lastRefreshAtMs = now
        Thread({
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(SERVERS_URL).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 5_000
                    readTimeout = 5_000
                    setRequestProperty("Accept", "application/json")
                }
                if (connection.responseCode !in 200..299) {
                    dispatchFallback(onUpdated)
                    return@Thread
                }
                val payload = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val serverArray = JSONObject(payload).optJSONObject(REGION_CODE)?.optJSONArray("hosts")
                if (serverArray == null) {
                    dispatchFallback(onUpdated)
                    return@Thread
                }
                val discovered = buildList {
                    for (index in 0 until serverArray.length()) {
                        val host = serverArray.optJSONObject(index)?.optString("hostname").orEmpty()
                            .trim().trimEnd('.').lowercase()
                        if (host.isNotBlank() && allowedSuffixes.any { host.endsWith(it) }) add(host)
                    }
                }.distinct()
                if (discovered.isEmpty()) {
                    dispatchFallback(onUpdated)
                } else {
                    val responsive = discovered.filter(::isProxyPortReachable)
                    synchronized(hostLock) {
                        // Keep the currently active host trusted until the profile has switched.
                        knownHosts = (knownHosts + responsive).distinct()
                    }
                    onUpdated(responsive)
                }
            } catch (error: Exception) {
                Log.w(TAG, "Could not refresh 1VPN free proxy nodes; checking shipped fallback nodes", error)
                dispatchFallback(onUpdated)
            } finally {
                connection?.disconnect()
                refreshRunning.set(false)
            }
        }, "nova-1vpn-discovery").apply { isDaemon = true; start() }
    }

    private fun dispatchFallback(onUpdated: (List<String>) -> Unit) {
        val responsive = fallbackHosts.filter(::isProxyPortReachable)
        synchronized(hostLock) { knownHosts = (knownHosts + responsive).distinct() }
        onUpdated(responsive)
    }

    private fun isProxyPortReachable(host: String): Boolean = runCatching {
        Socket().use { raw ->
            raw.connect(InetSocketAddress(host, 443), 2_500)
            raw.soTimeout = 2_500
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val ssl = factory.createSocket(raw, host, 443, true) as SSLSocket
            ssl.use { socket ->
                socket.soTimeout = 2_500
                val parameters = socket.sslParameters
                parameters.endpointIdentificationAlgorithm = "HTTPS"
                parameters.serverNames = listOf(SNIHostName(host))
                socket.sslParameters = parameters
                socket.startHandshake()
                val auth = Base64.getEncoder().encodeToString("$USERNAME:$PASSWORD".toByteArray(Charsets.UTF_8))
                val request = "CONNECT example.com:443 HTTP/1.1\r\n" +
                    "Host: example.com:443\r\n" +
                    "Proxy-Authorization: Basic $auth\r\n" +
                    "Proxy-Connection: keep-alive\r\n\r\n"
                socket.outputStream.write(request.toByteArray(Charsets.US_ASCII))
                socket.outputStream.flush()
                val statusLine = socket.inputStream.bufferedReader(Charsets.US_ASCII).use { it.readLine().orEmpty() }
                statusLine.split(' ').getOrNull(1)?.toIntOrNull() == 200
            }
        }
    }.getOrDefault(false)
}
