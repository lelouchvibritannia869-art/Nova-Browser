package com.nova.browser.ai

import com.nova.browser.IsolatedGeckoDownloadPolicy

import com.nova.browser.engine.TorProxyAvailability
import java.io.File
import java.io.FileOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request

internal data class PendingAgentDownload(
    val url: String, val title: String, val cancellation: BrowserAgentCancellationSignal,
    val latch: CountDownLatch = CountDownLatch(1),
    val result: AtomicReference<BrowserAgentActionResult?> = AtomicReference(null),
    val tempFile: AtomicReference<File?> = AtomicReference(null),
    val copyTask: AtomicReference<java.util.concurrent.Future<*>?> = AtomicReference(null),
    val networkCall: AtomicReference<okhttp3.Call?> = AtomicReference(null),
    val exportTask: AtomicReference<java.util.concurrent.Future<*>?> = AtomicReference(null),
    val exportOutput: AtomicReference<java.io.OutputStream?> = AtomicReference(null),
    val active: AtomicBoolean = AtomicBoolean(true)
) {
    fun abandon() {
        active.set(false)
        networkCall.getAndSet(null)?.cancel()
        copyTask.getAndSet(null)?.cancel(true)
        exportTask.getAndSet(null)?.cancel(true)
        runCatching { exportOutput.getAndSet(null)?.close() }
        runCatching { tempFile.getAndSet(null)?.delete() }
    }
}
internal data class AgentDownloadPayload(val file: File, val mimeType: String, val displayName: String)

/** Selects the isolated-download route without ever degrading Guest to DIRECT. */
internal object IsolatedAgentDownloadRoutePolicy {
    fun createProxy(
        isGuest: Boolean,
        torSocksPort: Int?,
        isTorReady: Boolean,
        isTorBound: Boolean,
        socksProbe: (Int, Int) -> Boolean
    ): Proxy {
        if (!isGuest) return Proxy.NO_PROXY
        val port = torSocksPort ?: 0
        check(isTorReady && isTorBound && port in 1..65_535 && socksProbe(port, 1_000)) {
            "Guest Tor is unavailable. The download was not sent directly."
        }
        return Proxy(Proxy.Type.SOCKS, InetSocketAddress(TorProxyAvailability.SOCKS_HOST, port))
    }
}

internal class IsolatedAgentDownloadClient(
    private val isGuest: () -> Boolean,
    private val torSocksPort: () -> Int?,
    private val isTorReady: () -> Boolean,
    private val isTorBound: () -> Boolean,
    private val storageDirectory: () -> File
) {
    fun validateUrl(value: String): String? = BrowserAgentDownloadUrlPolicy.rejectionReason(value)

    fun fetch(waiter: PendingAgentDownload): AgentDownloadPayload {
        val proxy = IsolatedAgentDownloadRoutePolicy.createProxy(
            isGuest = isGuest(),
            torSocksPort = torSocksPort(),
            isTorReady = isTorReady(),
            isTorBound = isTorBound(),
            socksProbe = TorProxyAvailability::hasSocksHandshake
        )
        val clientBuilder = OkHttpClient.Builder()
            .proxy(proxy)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
        if (!isGuest()) {
            clientBuilder.dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    val addresses = Dns.SYSTEM.lookup(hostname)
                    if (addresses.isEmpty() || addresses.any { BrowserAgentDownloadUrlPolicy.isNonPublicAddress(it) }) {
                        throw UnknownHostException("The download host resolved to a local or non-public address.")
                    }
                    return addresses
                }
            })
        }
        val client = clientBuilder.build()
        try {
            var currentUrl = waiter.url
            var redirects = 0
            while (true) {
                check(waiter.active.get() && !waiter.cancellation.isCancelled() && !Thread.currentThread().isInterrupted) {
                    "The isolated download was cancelled."
                }
                validateUrl(currentUrl)?.let { throw java.io.IOException(it) }
                val call = client.newCall(Request.Builder().url(currentUrl).get().build())
                waiter.networkCall.set(call)
                if (!waiter.active.get() || waiter.cancellation.isCancelled()) {
                    call.cancel()
                    throw java.io.IOException("The isolated download was cancelled.")
                }
                val response = call.execute()
                var redirectUrl: String? = null
                var payload: AgentDownloadPayload? = null
                try {
                    response.use { received ->
                    if (received.code in setOf(300, 301, 302, 303, 307, 308)) {
                        if (redirects >= MAX_AGENT_DOWNLOAD_REDIRECTS) throw java.io.IOException("The download exceeded the redirect limit.")
                        val location = received.header("Location")?.takeIf { it.isNotBlank() }
                            ?: throw java.io.IOException("The download redirect did not include a destination.")
                        val resolved = received.request.url.resolve(location)?.toString()
                            ?: throw java.io.IOException("The download redirect destination is invalid.")
                        validateUrl(resolved)?.let { throw java.io.IOException("Redirect blocked: $it") }
                        val oldScheme = received.request.url.scheme
                        val newScheme = runCatching { URI(resolved).scheme?.lowercase() }.getOrNull()
                        if (oldScheme == "https" && newScheme != "https") throw java.io.IOException("Nova blocked an HTTPS-to-HTTP download downgrade.")
                        redirects += 1
                        redirectUrl = resolved
                    } else {
                        if (received.code == 206) throw java.io.IOException("Partial download responses are not supported.")
                        if (!received.isSuccessful) throw java.io.IOException("The download server returned HTTP ${received.code}.")
                        val body = received.body ?: throw java.io.IOException("The download response did not contain a file body.")
                        val length = body.contentLength()
                        if (length > MAX_ISOLATED_DOWNLOAD_BYTES) throw java.io.IOException("The file exceeds the isolated download limit (250 MB).")
                        val fallbackName = received.request.url.encodedPath.substringAfterLast('/').takeIf { it.isNotBlank() } ?: "download"
                        val dispositionName = received.header("Content-Disposition")?.substringAfter("filename=", "")
                            ?.trim()?.trim('"')?.takeIf { it.isNotBlank() }
                        val displayName = (waiter.title.takeIf { it.isNotBlank() && it != "Nova download" } ?: dispositionName ?: fallbackName)
                            .replace(Regex("[^A-Za-z0-9._-]"), "_").take(120).ifBlank { "download" }
                        val mimeType = body.contentType()?.toString()?.substringBefore(';')?.takeIf { it.contains('/') } ?: "application/octet-stream"
                        val folder = File(storageDirectory(), "downloads").apply { mkdirs() }
                        val temp = File(folder, "${UUID.randomUUID()}-$displayName")
                        waiter.tempFile.set(temp)
                        body.byteStream().use { input -> FileOutputStream(temp).use { output ->
                            val buffer = ByteArray(8 * 1024)
                            var total = 0L
                            while (true) {
                                check(waiter.active.get() && !waiter.cancellation.isCancelled() && !Thread.currentThread().isInterrupted) {
                                    "The isolated download was cancelled."
                                }
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                require(total <= MAX_ISOLATED_DOWNLOAD_BYTES) { "The file exceeds the isolated download limit (250 MB)." }
                                output.write(buffer, 0, count)
                            }
                            output.fd.sync()
                        } }
                        payload = AgentDownloadPayload(temp, mimeType, displayName)
                    }
                }
                } finally {
                    waiter.networkCall.compareAndSet(call, null)
                }
                if (redirectUrl != null) {
                    currentUrl = redirectUrl!!
                    continue
                }
                return payload ?: throw java.io.IOException("The download response was empty.")
            }
        } finally {
            waiter.networkCall.getAndSet(null)?.cancel()
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
        }

    private companion object {
        const val MAX_ISOLATED_DOWNLOAD_BYTES = IsolatedGeckoDownloadPolicy.MAX_DOWNLOAD_BYTES
        const val MAX_AGENT_DOWNLOAD_REDIRECTS = IsolatedGeckoDownloadPolicy.MAX_REDIRECTS
    }
}
