package com.nova.browser.engine

import android.content.Context
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** Verifies Orbot is installed and that the SOCKS route actually exits through Tor. */
object TorProxyAvailability {
    const val ORBOT_PACKAGE = "org.torproject.android"
    const val SOCKS_HOST = "127.0.0.1"
    const val SOCKS_PORT = 9050
    private const val TOR_CHECK_URL = "https://check.torproject.org/api/ip"

    @Suppress("DEPRECATION")
    fun isReady(context: Context, timeoutMs: Int = 5_000): Boolean {
        val app = context.applicationContext
        val orbotInstalled = runCatching {
            app.packageManager.getPackageInfo(ORBOT_PACKAGE, 0)
        }.isSuccess
        if (!orbotInstalled) return false

        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress(SOCKS_HOST, SOCKS_PORT))
        if (!hasSocksHandshake(timeoutMs.coerceAtMost(1_200))) return false
        return verifiesTorExit(proxy, timeoutMs)
    }

    private fun hasSocksHandshake(timeoutMs: Int): Boolean = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(SOCKS_HOST, SOCKS_PORT), timeoutMs)
            socket.soTimeout = timeoutMs
            socket.getOutputStream().apply {
                write(byteArrayOf(0x05, 0x01, 0x00))
                flush()
            }
            val input = socket.getInputStream()
            input.read() == 0x05 && input.read() == 0x00
        }
    }.getOrDefault(false)

    internal fun isTorCheckResponse(payload: String): Boolean = runCatching {
        JSONObject(payload).optBoolean("IsTor", false)
    }.getOrDefault(false)

    private fun verifiesTorExit(proxy: Proxy, timeoutMs: Int): Boolean {
        var connection: HttpsURLConnection? = null
        return try {
            connection = (URL(TOR_CHECK_URL).openConnection(proxy) as HttpsURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                useCaches = false
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Cache-Control", "no-cache")
            }
            if (connection.responseCode != 200) return false
            val payload = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            isTorCheckResponse(payload)
        } catch (_: Exception) {
            false
        } finally {
            connection?.disconnect()
        }
    }
}
