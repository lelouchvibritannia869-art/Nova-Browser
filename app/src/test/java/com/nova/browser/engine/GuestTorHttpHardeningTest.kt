package com.nova.browser.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.Base64
import java.util.IdentityHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class GuestTorHttpHardeningTest {
    private val ports = IdentityHashMap<GuestTorIsolationRelay, Int>()
    private val origins = IdentityHashMap<GuestTorIsolationRelay, FakeOrigin>()

    @Test
    fun rejectsMalformedRequestLinesAndMethods() = rejected(
        "GARBAGE",
        "GET  http://example.com/ HTTP/1.1",
        "GET http://example.com/ HTTP/2.0",
        "G(T http://example.com/ HTTP/1.1",
        "TRACE http://example.com/ HTTP/1.1",
        "connect example.com:443 HTTP/1.1",
        "GET http://example.com/\u00e9 HTTP/1.1",
        "GET /relative HTTP/1.1",
    )

    @Test
    fun rejectsInvalidDestinationHosts() {
        listOf(
            "[example.com]:443",
            "b\u00fccher.example:443",
            "xn--a:443",
            "127.1:443",
            "0x7f.0.0.1:443",
            "999.1.1.1:443",
            "[1::2::3]:443",
            "example..com:443",
            "-bad.com:443",
            "example.com:0",
            "example.com:65536",
            "example.com",
        ).forEach { authority ->
            withRelay { relay, tor ->
                val reply = exchange(relay, "CONNECT $authority HTTP/1.1", "Host: $authority")
                assertTrue("$authority -> $reply", reply.isEmpty() || reply.startsWith("HTTP/1.1 400"))
                assertEquals(authority, 0, tor.connections)
            }
        }
    }

    @Test
    fun rejectsUnsafeFramingHeaders() {
        listOf(
            "Content-Length: 4\r\nContent-Length: 4",
            "Content-Length: 4\r\nContent-Length: 5",
            "Content-Length: 4, 4",
            "Content-Length: +4",
            "Content-Length: 9999999999999999999",
            "Content-Length: 4\r\nTransfer-Encoding: chunked",
            "Transfer-Encoding: chunked",
            "Content-Length : 4",
            "Content-Length: 4\r\nConnection: content-length",
            "Content-Length: 4\r\nConnection: close, Host",
            "X-A: b\r\n folded",
            "X-A: b\nContent-Length: 4",
        ).forEach { headers ->
            withRelay { relay, tor ->
                val reply = exchange(relay, "POST http://example.com/ HTTP/1.1", "Host: example.com\r\n$headers", "DATA")
                assertTrue("$headers -> $reply", reply.isEmpty() || reply.startsWith("HTTP/1.1 400"))
                assertEquals(headers, 0, tor.connections)
            }
        }
    }

    @Test
    fun zeroLengthBodyKeepsUpstreamWriteSideOpenForTheResponse() {
        listOf("Content-Length: 0", "X-None: 1").forEach { header ->
            withRelay { relay, tor ->
                val reply = exchange(relay, "POST http://example.com/ HTTP/1.1", "Host: example.com\r\n$header")
                assertTrue(reply, reply.endsWith("OK"))
                assertFalse("Upstream saw EOF before responding; Tor would drop the stream", tor.eofBeforeResponse)
            }
        }
    }

    @Test
    fun binaryBodyIsPreservedByteForByteAtBufferBoundaries() {
        listOf(1, 16 * 1024 - 1, 16 * 1024, 16 * 1024 + 1).forEach { size ->
            withRelay(expectedBody = size) { relay, tor ->
                val body = ByteArray(size) { (it % 256).toByte() }
                exchange(relay, "PUT http://example.com/ HTTP/1.1", "Host: example.com\r\nContent-Length: $size", body)
                assertArrayEquals(body, tor.body())
            }
        }
    }

    @Test
    fun connectPreservesBytesCoalescedWithTheHeaders() = withRelay(tunnelBytes = 7) { relay, tor ->
        val reply = exchange(relay, "CONNECT example.com:443 HTTP/1.1", "Host: example.com:443", "\u0016\u0003\u0001HELO")
        assertTrue(reply, reply.startsWith("HTTP/1.1 200"))
        assertEquals("\u0016\u0003\u0001HELO", tor.received())
    }

    @Test
    fun connectSuccessResponseIsFlushedBeforeImmediateTorPayload() {
        val banner = "TOR-BANNER".toByteArray(Charsets.ISO_8859_1)
        withRelay(initialTunnelPayload = banner) { relay, _ ->
            val credentials = requireNotNull(relay.clientCredentialsOrNull())
            val token = Base64.getEncoder().encodeToString(
                "${credentials.username}:${credentials.password}".toByteArray(),
            )
            Socket(InetAddress.getByName("127.0.0.1"), ports.getValue(relay)).use { socket ->
                socket.soTimeout = 3_000
                socket.getOutputStream().write(
                    ("CONNECT example.com:443 HTTP/1.1\r\n" +
                        "Host: example.com:443\r\nProxy-Authorization: Basic $token\r\n\r\n")
                        .toByteArray(Charsets.ISO_8859_1),
                )
                val responseHeader = ByteArrayOutputStream()
                var state = 0
                while (state != 4) {
                    val next = socket.getInputStream().read()
                    assertTrue("Relay closed before CONNECT response", next >= 0)
                    responseHeader.write(next)
                    state = when (state) {
                        0 -> if (next == 13) 1 else 0
                        1 -> if (next == 10) 2 else if (next == 13) 1 else 0
                        2 -> if (next == 13) 3 else 0
                        else -> if (next == 10) 4 else if (next == 13) 1 else 0
                    }
                }
                assertTrue(
                    String(responseHeader.toByteArray(), Charsets.ISO_8859_1)
                        .startsWith("HTTP/1.1 200 Connection Established"),
                )
                val receivedBanner = ByteArray(banner.size)
                var offset = 0
                while (offset < receivedBanner.size) {
                    val count = socket.getInputStream().read(receivedBanner, offset, receivedBanner.size - offset)
                    assertTrue("Relay closed before forwarding the Tor payload", count >= 0)
                    offset += count
                }
                assertArrayEquals(banner, receivedBanner)
            }
        }
    }

    @Test
    fun failedAuthenticationNeverOpensAnUpstreamConnection() = withRelay { relay, tor ->
        Socket(InetAddress.getByName("127.0.0.1"), ports.getValue(relay)).use { socket ->
            socket.soTimeout = 3_000
            socket.getOutputStream().write(
                "CONNECT example.com:443 HTTP/1.1\r\nHost: example.com:443\r\nProxy-Authorization: Basic eDp5\r\n\r\n"
                    .toByteArray(),
            )
            val status = socket.getInputStream().bufferedReader().readLine()
            assertEquals("HTTP/1.1 407 Proxy Authentication Required", status)
        }
        assertEquals(0, tor.connections)
    }

    @Test
    fun proxyCredentialsNeverReachTheOrigin() = withRelay { relay, tor ->
        val credentials = requireNotNull(relay.clientCredentialsOrNull())
        val token = Base64.getEncoder().encodeToString("${credentials.username}:${credentials.password}".toByteArray())
        val reply = exchange(relay, "GET http://example.com/ HTTP/1.1", "Host: example.com")
        listOf("Proxy-Authorization", token, credentials.password).forEach { secret ->
            assertFalse(tor.received().contains(secret))
            assertFalse(reply.contains(secret))
        }
    }


    @Test
    fun restartedRelayRejectsCredentialsFromThePreviousInstance() {
        var stale = ""
        withRelay { relay, _ ->
            val old = requireNotNull(relay.clientCredentialsOrNull())
            stale = Base64.getEncoder().encodeToString("${old.username}:${old.password}".toByteArray())
        }
        withRelay { relay, tor ->
            Socket(InetAddress.getByName("127.0.0.1"), ports.getValue(relay)).use { socket ->
                socket.soTimeout = 3_000
                socket.getOutputStream().write(
                    "CONNECT example.com:443 HTTP/1.1\r\nHost: example.com:443\r\nProxy-Authorization: Basic $stale\r\n\r\n"
                        .toByteArray(),
                )
                val status = socket.getInputStream().bufferedReader().readLine()
                assertEquals("HTTP/1.1 407 Proxy Authentication Required", status)
            }
            assertEquals(0, tor.connections)
        }
    }

    @Test
    fun finishedPlainHttpExchangeClosesAClientThatStaysOpen() = withRelay { relay, _ ->
        val credentials = requireNotNull(relay.clientCredentialsOrNull())
        val token = Base64.getEncoder().encodeToString("${credentials.username}:${credentials.password}".toByteArray())
        Socket(InetAddress.getByName("127.0.0.1"), ports.getValue(relay)).use { socket ->
            socket.soTimeout = 3_000
            socket.getOutputStream().write(
                "GET http://example.com/ HTTP/1.1\r\nHost: example.com\r\nProxy-Authorization: Basic $token\r\n\r\n"
                    .toByteArray(),
            )
            // readBytes returns only on EOF; a tunnel that stays open times out and fails.
            assertTrue(String(socket.getInputStream().readBytes(), Charsets.ISO_8859_1).endsWith("OK"))
        }
    }

    @Test
    fun credentialsAreRedactedFromDiagnostics() = withRelay { relay, _ ->
        val credentials = requireNotNull(relay.clientCredentialsOrNull())
        assertFalse(credentials.toString().contains(credentials.password))
        assertFalse(credentials.toString().contains(credentials.username))
    }

    private fun rejected(vararg requestLines: String) {
        requestLines.forEach { line ->
            withRelay { relay, tor ->
                val reply = exchange(relay, line, "Host: example.com")
                assertTrue("$line -> $reply", reply.isEmpty() || reply.startsWith("HTTP/1.1 400"))
                assertEquals(line, 0, tor.connections)
            }
        }
    }

    private fun withRelay(
        expectedBody: Int = 0,
        tunnelBytes: Int = 0,
        initialTunnelPayload: ByteArray = byteArrayOf(),
        block: (GuestTorIsolationRelay, FakeOrigin) -> Unit,
    ) {
        FakeOrigin(expectedBody, tunnelBytes, initialTunnelPayload).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                ports[relay] = relay.start()
                origins[relay] = tor
                assertTrue(relay.activateSiteForUri("http://example.com"))
                block(relay, tor)
            }
        }
    }

    private fun exchange(relay: GuestTorIsolationRelay, line: String, headers: String, body: String = "") =
        exchange(relay, line, headers, body.toByteArray(Charsets.ISO_8859_1))

    private fun exchange(relay: GuestTorIsolationRelay, line: String, headers: String, body: ByteArray): String {
        val credentials = requireNotNull(relay.clientCredentialsOrNull())
        val token = Base64.getEncoder().encodeToString("${credentials.username}:${credentials.password}".toByteArray())
        val port = ports.getValue(relay)
        Socket(InetAddress.getByName("127.0.0.1"), port).use { socket ->
            socket.soTimeout = 3_000
            val head = "$line\r\n$headers\r\nProxy-Authorization: Basic $token\r\n\r\n".toByteArray(Charsets.ISO_8859_1)
            socket.getOutputStream().write(head + body)
            val reply = ByteArrayOutputStream()
            try {
                val buffer = ByteArray(1024)
                while (true) {
                    val count = socket.getInputStream().read(buffer)
                    if (count < 0) break
                    reply.write(buffer, 0, count)
                    if (reply.toString("ISO-8859-1").let { it.startsWith("HTTP/1.1 200 Connection") || it.endsWith("OK") }) {
                        if (line.startsWith("CONNECT ")) origins.getValue(relay).awaitTunnelBytes()
                        break
                    }
                }
            } catch (error: SocketTimeoutException) {
                throw AssertionError("Timed out waiting for the relay response to $line.", error)
            } catch (_: SocketException) {
                // A rejected request may be reset after the error response.
            }
            return reply.toString("ISO-8859-1")
        }
    }

    /** Minimal SOCKS5 peer standing in for Tor and the origin server. */
    private class FakeOrigin(
        private val expectedBody: Int,
        private val tunnelBytes: Int,
        private val initialTunnelPayload: ByteArray,
    ) : Closeable {
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val bytes = ByteArrayOutputStream()
        private val accepted = CopyOnWriteArrayList<Socket>()
        @Volatile var eofBeforeResponse = false
        private val tunnelRecorded = CountDownLatch(1)
        val port: Int get() = server.localPort
        val connections: Int get() = accepted.size

        init {
            thread(isDaemon = true) {
                runCatching {
                    while (true) {
                        val socket = server.accept()
                        accepted.add(socket)
                        thread(isDaemon = true) { runCatching { serve(socket) } }
                    }
                }
            }
        }

        fun awaitTunnelBytes() {
            if (tunnelBytes > 0) check(tunnelRecorded.await(3, TimeUnit.SECONDS)) { "tunnel bytes not received" }
        }

        fun received(): String = synchronized(bytes) { bytes.toString("ISO-8859-1") }

        fun body(): ByteArray = synchronized(bytes) {
            val all = bytes.toByteArray()
            val start = String(all, Charsets.ISO_8859_1).indexOf("\r\n\r\n") + 4
            all.copyOfRange(start, all.size)
        }

        private fun serve(socket: Socket) {
            val input = socket.getInputStream()
            val output = socket.getOutputStream()
            input.exactly(3)
            output.write(byteArrayOf(5, 2))
            input.exactly(1)
            input.exactly(input.read())
            input.exactly(input.read())
            output.write(byteArrayOf(1, 0))
            val header = input.exactly(4)
            input.exactly(if (header[3].toInt() == 3) input.read() else if (header[3].toInt() == 1) 4 else 16)
            input.exactly(2)
            output.write(byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, 1, -69))
            if (initialTunnelPayload.isNotEmpty()) {
                output.write(initialTunnelPayload)
                output.flush()
            }
            if (tunnelBytes > 0) {
                record(input.exactly(tunnelBytes))
                tunnelRecorded.countDown()
                return
            }
            var tail = ""
            while (!tail.endsWith("\r\n\r\n")) {
                val next = input.exactly(1)
                record(next)
                tail = (tail + next[0].toInt().toChar()).takeLast(4)
            }
            if (expectedBody > 0) record(input.exactly(expectedBody))
            // Wait briefly: a premature half-close from the relay shows up as EOF here.
            socket.soTimeout = 300
            try {
                val extra = input.read()
                if (extra < 0) eofBeforeResponse = true else record(byteArrayOf(extra.toByte()))
            } catch (_: SocketTimeoutException) {
                // Expected: the write side is still open.
            }
            output.write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nOK".toByteArray())
            output.flush()
            socket.close()
        }

        private fun record(data: ByteArray) = synchronized(bytes) { bytes.write(data) }

        private fun InputStream.exactly(size: Int): ByteArray {
            val data = ByteArray(size)
            var offset = 0
            while (offset < size) {
                val count = read(data, offset, size - offset)
                check(count >= 0) { "peer closed" }
                offset += count
            }
            return data
        }

        override fun close() {
            server.close()
            accepted.forEach { runCatching { it.close() } }
        }
    }
}
