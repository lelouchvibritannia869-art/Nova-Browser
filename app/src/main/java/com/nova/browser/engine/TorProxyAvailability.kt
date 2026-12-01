package com.nova.browser.engine

import android.content.Context
import android.content.pm.PackageManager
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import java.util.concurrent.Executor
import javax.net.ssl.HttpsURLConnection

/** Guest mode is enabled only when Orbot is installed and the SOCKS route exits through Tor. */
object TorProxyAvailability {
    const val ORBOT_PACKAGE = "org.torproject.android"
    const val SOCKS_HOST = "127.0.0.1"
    const val SOCKS_PORT = 9050
    private const val TOR_CHECK_URL = "https://check.torproject.org/api/ip"

    fun checkAsync(
        worker: Executor,
        callbackExecutor: Executor,
        probe: () -> Boolean,
        callback: (Boolean) -> Unit
    ) {
        worker.execute {
            val ready = runCatching(probe).getOrDefault(false)
            callbackExecutor.execute { callback(ready) }
        }
    }

    fun isReady(context: Context, timeoutMs: Int = 5_000): Boolean = runCatching {
        val installed = if (android.os.Build.VERSION.SDK_INT >= 33) {
            context.packageManager.getPackageInfo(ORBOT_PACKAGE, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(ORBOT_PACKAGE, 0)
        }
        installed.packageName == ORBOT_PACKAGE
    }.getOrDefault(false) && hasSocksHandshake(timeoutMs) && verifiesTorExit(timeoutMs)

    fun hasSocksHandshake(timeoutMs: Int = 1_000): Boolean = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(SOCKS_HOST, SOCKS_PORT), timeoutMs)
            socket.soTimeout = timeoutMs
            socket.getOutputStream().apply { write(byteArrayOf(0x05, 0x01, 0x00)); flush() }
            val input = socket.getInputStream()
            input.read() == 0x05 && input.read() == 0x00
        }
    }.getOrDefault(false)

    private fun verifiesTorExit(timeoutMs: Int): Boolean = runCatching {
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress(SOCKS_HOST, SOCKS_PORT))
        val connection = (URL(TOR_CHECK_URL).openConnection(proxy) as HttpsURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            requestMethod = "GET"
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
        }
        try {
            connection.responseCode == 200 && isTorCheckResponse(
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            )
        } finally {
            connection.disconnect()
        }
    }.getOrDefault(false)

    internal fun isTorCheckResponse(payload: String): Boolean = runCatching {
        JSONObject(payload).optBoolean("IsTor", false)
    }.getOrDefault(false)
}
