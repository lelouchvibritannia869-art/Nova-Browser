package com.nova.browser.ai

import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class TorSocksRemoteDnsTest {
    @Test fun socksProxyReceivesHostnameInsteadOfLocalDnsResult() {
        val origin = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val proxy = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val observedHost = AtomicReference<String?>(null)
        val proxyReady = CountDownLatch(1)
        var client: OkHttpClient? = null
        val originThread = Thread {
            origin.accept().use { socket ->
                socket.soTimeout = 5_000
                val input = socket.getInputStream()
                var matched = 0
                while (matched < 4) {
                    val value = input.read()
                    if (value < 0) break
                    matched = when {
                        value == "\r\n\r\n"[matched].code -> matched + 1
                        value == 13 -> 1
                        else -> 0
                    }
                }
                socket.getOutputStream().apply {
                    write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nOK".toByteArray())
                    flush()
                }
            }
        }.apply { isDaemon = true; start() }
        val proxyThread = Thread {
            proxy.accept().use { client ->
                val input = DataInputStream(client.getInputStream())
                val output = client.getOutputStream()
                val version = input.readUnsignedByte()
                val methodCount = input.readUnsignedByte()
                repeat(methodCount) { input.readUnsignedByte() }
                if (version != 5) return@use
                output.write(byteArrayOf(5, 0)); output.flush()
                val requestVersion = input.readUnsignedByte()
                val command = input.readUnsignedByte()
                input.readUnsignedByte()
                val addressType = input.readUnsignedByte()
                val host = when (addressType) {
                    1 -> { val bytes = ByteArray(4); input.readFully(bytes); InetAddress.getByAddress(bytes).hostAddress }
                    3 -> { val bytes = ByteArray(input.readUnsignedByte()); input.readFully(bytes); String(bytes, Charsets.UTF_8) }
                    4 -> { val bytes = ByteArray(16); input.readFully(bytes); InetAddress.getByAddress(bytes).hostAddress }
                    else -> "invalid"
                }
                val port = input.readUnsignedShort()
                observedHost.set(host)
                proxyReady.countDown()
                if (requestVersion != 5 || command != 1 || addressType != 3 || port != origin.localPort) return@use
                Socket("127.0.0.1", origin.localPort).use { upstream ->
                    output.write(byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, 0, 0)); output.flush()
                    val toOrigin = Thread { runCatching { client.getInputStream().copyTo(upstream.getOutputStream()) } }.apply { isDaemon = true; start() }
                    runCatching { upstream.getInputStream().copyTo(output) }
                    toOrigin.join(1_000)
                }
            }
        }.apply { isDaemon = true; start() }
        try {
            client = OkHttpClient.Builder()
                .proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", proxy.localPort)))
                .retryOnConnectionFailure(false)
                .followRedirects(false)
                .build()
            client!!.newCall(Request.Builder().url("http://remote-dns.test:${origin.localPort}/probe").build()).execute().use { response ->
                assertTrue(response.isSuccessful)
                assertEquals("OK", response.body?.string())
            }
            assertTrue(proxyReady.await(2, TimeUnit.SECONDS))
            assertEquals("remote-dns.test", observedHost.get())
        } finally {
            runCatching { origin.close() }; runCatching { proxy.close() }
            client?.connectionPool?.evictAll(); client?.dispatcher?.executorService?.shutdown()
            originThread.join(1_000); proxyThread.join(1_000)
        }
    }
}
