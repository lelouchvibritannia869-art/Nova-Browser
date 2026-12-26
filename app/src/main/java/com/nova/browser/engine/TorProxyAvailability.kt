package com.nova.browser.engine

import android.content.Context
import android.content.pm.PackageManager
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection

/** Tor readiness checks used by Nova Guest mode. */
object TorProxyAvailability {
    const val ORBOT_PACKAGE = "org.torproject.android"
    const val SOCKS_HOST = "127.0.0.1"
    const val SOCKS_PORT = 9050
    private const val TOR_CHECK_URL = "https://check.torproject.org/api/ip"
    private const val MAX_TOR_RESPONSE_BYTES = 4_096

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

    fun verifiesTorExit(port: Int, timeoutMs: Int = 20_000): Boolean {
        if (port !in 1..65_535) return false
        val connectionRef = AtomicReference<HttpsURLConnection?>()
        val task = FutureTask<Boolean> {
            val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress(SOCKS_HOST, port))
            val connection = (URL(TOR_CHECK_URL).openConnection(proxy) as HttpsURLConnection).apply {
                connectTimeout = timeoutMs.coerceAtLeast(1)
                readTimeout = timeoutMs.coerceAtLeast(1)
                requestMethod = "GET"
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/json")
            }
            connectionRef.set(connection)
            try {
                if (connection.responseCode != 200) return@FutureTask false
                val payload = connection.inputStream.use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(512)
                    while (output.size() <= MAX_TOR_RESPONSE_BYTES) {
                        val count = input.read(buffer, 0, minOf(buffer.size, MAX_TOR_RESPONSE_BYTES + 1 - output.size()))
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                    if (output.size() > MAX_TOR_RESPONSE_BYTES) return@FutureTask false
                    output.toString(Charsets.UTF_8.name())
                }
                isTorCheckResponse(payload)
            } finally {
                connection.disconnect()
            }
        }
        Thread(task, "Nova-Embedded-Tor-Exit-Check").apply { isDaemon = true; start() }
        return try {
            task.get(timeoutMs.coerceAtLeast(1).toLong(), TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            connectionRef.get()?.disconnect()
            task.cancel(true)
            false
        }
    }

    fun isReady(context: Context, timeoutMs: Int = 5_000): Boolean = runCatching {
        val installed = if (android.os.Build.VERSION.SDK_INT >= 33) {
            context.packageManager.getPackageInfo(ORBOT_PACKAGE, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(ORBOT_PACKAGE, 0)
        }
        if (installed.packageName != ORBOT_PACKAGE) return@runCatching false
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs.toLong())
        if (!hasSocksHandshake((timeoutMs / 2).coerceAtLeast(1))) return@runCatching false
        val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()).coerceAtLeast(1).toInt()
        if (System.nanoTime() >= deadline) return@runCatching false
        verifiesTorExit(remainingMs)
    }.getOrDefault(false)

    /** Confirms the Tor SOCKS listener accepts the username/password method required for circuit isolation. */
    fun supportsSocksUsernamePassword(port: Int, timeoutMs: Int = 3_000): Boolean {
        if (port !in 1..65_535) return false
        return runCatching {
            Socket().use { socket ->
                val phaseTimeout = (timeoutMs / 2).coerceAtLeast(1)
                socket.connect(InetSocketAddress(SOCKS_HOST, port), phaseTimeout)
                socket.soTimeout = phaseTimeout
                val input = socket.getInputStream()
                val output = socket.getOutputStream()
                output.write(byteArrayOf(0x05, 0x01, 0x02))
                output.flush()
                if (input.read() != 0x05 || input.read() != 0x02) return@use false
                val username = randomProbeCredential()
                val password = randomProbeCredential()
                output.write(byteArrayOf(0x01, username.size.toByte()))
                output.write(username)
                output.write(password.size)
                output.write(password)
                output.flush()
                input.read() == 0x01 && input.read() == 0x00
            }
        }.getOrDefault(false)
    }

    fun hasSocksHandshake(timeoutMs: Int = 1_000): Boolean = hasSocksHandshake(SOCKS_PORT, timeoutMs)

    fun hasSocksHandshake(port: Int, timeoutMs: Int = 1_000): Boolean {
        if (port !in 1..65_535) return false
        return runCatching {
            Socket().use { socket ->
                val phaseTimeout = (timeoutMs / 2).coerceAtLeast(1)
                socket.connect(InetSocketAddress(SOCKS_HOST, port), phaseTimeout)
                socket.soTimeout = phaseTimeout
                socket.getOutputStream().apply { write(byteArrayOf(0x05, 0x01, 0x00)); flush() }
                val input = socket.getInputStream()
                input.read() == 0x05 && input.read() == 0x00
            }
        }.getOrDefault(false)
    }

    private fun verifiesTorExit(timeoutMs: Int): Boolean {
        val connectionRef = AtomicReference<HttpsURLConnection?>()
        val task = FutureTask<Boolean> {
            val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress(SOCKS_HOST, SOCKS_PORT))
            val connection = (URL(TOR_CHECK_URL).openConnection(proxy) as HttpsURLConnection).apply {
                connectTimeout = timeoutMs.coerceAtLeast(1)
                readTimeout = timeoutMs.coerceAtLeast(1)
                requestMethod = "GET"
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/json")
            }
            connectionRef.set(connection)
            try {
                if (connection.responseCode != 200) return@FutureTask false
                val payload = connection.inputStream.use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(512)
                    while (output.size() <= MAX_TOR_RESPONSE_BYTES) {
                        val count = input.read(buffer, 0, minOf(buffer.size, MAX_TOR_RESPONSE_BYTES + 1 - output.size()))
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                    if (output.size() > MAX_TOR_RESPONSE_BYTES) return@FutureTask false
                    output.toString(Charsets.UTF_8.name())
                }
                isTorCheckResponse(payload)
            } finally {
                connection.disconnect()
            }
        }
        Thread(task, "Nova-Tor-readiness").apply { isDaemon = true; start() }
        return try {
            task.get(timeoutMs.coerceAtLeast(1).toLong(), TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            connectionRef.get()?.disconnect()
            task.cancel(true)
            false
        } catch (_: Exception) {
            connectionRef.get()?.disconnect()
            false
        }
    }

    internal fun isTorCheckResponse(payload: String): Boolean = runCatching {
        // Require a JSON boolean true. A string "true" or any other value must
        // not satisfy the IsTor=true gate; Guest browsing must never be
        // restored on a weakly-typed or coerced value.
        JSONObject(payload).opt("IsTor") == true
    }.getOrDefault(false)

    private fun randomProbeCredential(): ByteArray {
        val bytes = ByteArray(24)
        PROBE_RANDOM.nextBytes(bytes)
        return bytes.joinToString("") { value ->
            "%02x".format(Locale.ROOT, value.toInt() and 0xff)
        }.toByteArray(Charsets.US_ASCII)
    }

    private val PROBE_RANDOM = SecureRandom()

}
