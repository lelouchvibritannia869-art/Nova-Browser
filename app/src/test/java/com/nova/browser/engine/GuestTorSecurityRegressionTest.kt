package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class GuestTorSecurityRegressionTest {
    @Test
    fun onionServiceDestinationIsForwardedToTorWithoutLocalResolution() {
        val onionHost = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.onion"
        RecordingTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("http://$onionHost/"))
                connectThroughRelay(relay, "$onionHost:443")
                assertTrue(tor.awaitDestination(onionHost))
            }
        }
    }

    @Test
    fun daemonLossInvalidatesOldRelayAndRecoveryRequiresFreshRelayInstance() {
        val ready = AtomicBoolean(true)
        val destination = "after-recovery.example.onion"
        RecordingTorSocksServer().use { tor ->
            val oldRelay = GuestTorIsolationRelay(tor.port) { ready.get() }
            try {
                val oldPort = oldRelay.start()
                assertTrue(oldRelay.activateSiteForUri("https://example.com/"))
                ready.set(false)
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                while (oldRelay.isRunningForTests() && System.nanoTime() < deadline) Thread.sleep(20)
                assertFalse(oldRelay.isRunningForTests())
                assertEquals(0, oldRelay.localPort)
                assertEquals(null, oldRelay.clientCredentialsOrNull())
                assertLocalConnectionClosed(oldPort)

                ready.set(true)
                assertThrows(IllegalStateException::class.java) { oldRelay.start() }
                GuestTorIsolationRelay(tor.port) { ready.get() }.use { recoveredRelay ->
                    recoveredRelay.start()
                    assertTrue(recoveredRelay.activateSiteForUri("https://example.com/"))
                    connectThroughRelay(recoveredRelay, "$destination:443")
                    assertTrue(tor.awaitDestination(destination))
                }
            } finally {
                oldRelay.close()
            }
        }
    }

    @Test
    fun guestTorRouteDoesNotLeakIntoNormalOrPrivateModes() {
        assertEquals(
            BrowserNetworkPlan(EngineType.GECKO, BrowserNetworkRoute.TOR),
            BrowserNetworkRoutingPolicy.select(TabMode.GUEST, oneVpnEnabled = false),
        )
        assertEquals(
            BrowserNetworkPlan(EngineType.GECKO, BrowserNetworkRoute.DIRECT),
            BrowserNetworkRoutingPolicy.select(TabMode.PRIVATE, oneVpnEnabled = false),
        )
        assertEquals(
            BrowserNetworkPlan(EngineType.CEFRIUM, BrowserNetworkRoute.DIRECT),
            BrowserNetworkRoutingPolicy.select(TabMode.NORMAL, oneVpnEnabled = false),
        )
    }

    @Test
    fun guestTorProfileDisablesDirectFallbackAndLeakProneTransports() {
        val config = GeckoTorRuntimeConfig.yaml(9157)
        listOf(
            "network.proxy.http: \"127.0.0.1\"",
            "network.proxy.http_port: 9157",
            "network.proxy.ssl: \"127.0.0.1\"",
            "network.proxy.ssl_port: 9157",
            "network.proxy.failover_direct: false",
            "network.proxy.no_proxies_on: \"\"",
            "network.dns.disableIPv6: true",
            "network.http.http3.enable: false",
            "network.http.altsvc.enabled: false",
            "media.peerconnection.enabled: false",
            "network.dns.disablePrefetch: true",
            "network.prefetch-next: false",
        ).forEach { preference -> assertTrue("Missing $preference", config.contains(preference)) }
    }

    @Test
    fun runtimeRequiresFreshBootstrapAndVerificationAfterDaemonLoss() {
        val state = GuestTorRuntimeState()
        assertTrue(state.beginStart())
        assertTrue(state.markBootstrapping())
        assertTrue(state.beginVerification())
        assertTrue(state.markReady())
        assertTrue(state.markFailed())
        assertTrue(state.beginStart())
        assertEquals(GuestTorRuntimePhase.STARTING, state.phase)
        assertTrue(state.markBootstrapping())
        assertTrue(state.beginVerification())
        assertTrue(state.markReady())
        assertEquals(GuestTorRuntimePhase.READY, state.phase)
    }

    private fun connectThroughRelay(relay: GuestTorIsolationRelay, authority: String) {
        val credentials = requireNotNull(relay.clientCredentialsOrNull())
        Socket().use { socket ->
            socket.connect(java.net.InetSocketAddress("127.0.0.1", relay.localPort), 2_000)
            socket.soTimeout = 5_000
            val token = Base64.getEncoder().encodeToString(
                "${credentials.username}:${credentials.password}".toByteArray(StandardCharsets.US_ASCII),
            )
            val request = """
                CONNECT $authority HTTP/1.1
                Host: $authority
                Proxy-Authorization: Basic $token
            """.trimIndent().replace("\n", "\r\n") + "\r\n\r\n"
            socket.getOutputStream().write(request.toByteArray(StandardCharsets.US_ASCII))
            socket.getOutputStream().flush()
            assertTrue(readHttpHeader(socket.getInputStream()).startsWith("HTTP/1.1 200"))
        }
    }

    private fun assertLocalConnectionClosed(port: Int) {
        Socket().use { socket ->
            val closedByPeer = try {
                socket.connect(java.net.InetSocketAddress("127.0.0.1", port), 2_000)
                socket.soTimeout = 2_000
                socket.getInputStream().read() == -1
            } catch (_: java.net.SocketException) {
                // Connection refused is also the expected result after the listener is invalidated.
                true
            }
            assertTrue("Relay must close or refuse the invalidated local listener", closedByPeer)
        }
    }

    private fun readHttpHeader(input: java.io.InputStream): String {
        val bytes = ByteArrayOutputStream()
        var state = 0
        while (bytes.size() < 16 * 1024) {
            val next = input.read()
            if (next < 0) throw java.io.EOFException("HTTP proxy closed before response headers.")
            bytes.write(next)
            state = when (state) {
                0 -> if (next == 13) 1 else 0
                1 -> if (next == 10) 2 else if (next == 13) 1 else 0
                2 -> if (next == 13) 3 else 0
                else -> if (next == 10) 4 else if (next == 13) 1 else 0
            }
            if (state == 4) {
                return String(bytes.toByteArray(), StandardCharsets.ISO_8859_1)
            }
        }
        throw IllegalStateException("HTTP response headers exceeded test limit.")
    }

    private class RecordingTorSocksServer : Closeable {
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val recorded = CountDownLatch(1)
        private val hosts = ConcurrentLinkedQueue<String>()
        @Volatile
        private var closed = false
        val port: Int get() = server.localPort

        init {
            Thread({
                while (!closed) {
                    try {
                        server.accept().use(::serve)
                    } catch (_: Exception) {
                        if (closed) return@Thread
                    }
                }
            }, "guest-tor-test-socks").apply {
                isDaemon = true
                start()
            }
        }

        fun awaitDestination(host: String): Boolean = recorded.await(3, TimeUnit.SECONDS) && hosts.contains(host)

        private fun readExact(input: java.io.InputStream, size: Int): ByteArray {
            val result = ByteArray(size)
            var offset = 0
            while (offset < size) {
                val count = input.read(result, offset, size - offset)
                check(count >= 0) { "SOCKS peer closed during test handshake." }
                offset += count
            }
            return result
        }

        private fun serve(socket: Socket) {
            socket.soTimeout = 2_000
            val input = socket.getInputStream()
            val output = socket.getOutputStream()
            readExact(input, 3)
            output.write(byteArrayOf(0x05, 0x02))
            output.flush()
            val authHeader = readExact(input, 2)
            val usernameLength = authHeader[1].toInt() and 0xff
            readExact(input, usernameLength)
            val passwordLength = input.read()
            readExact(input, passwordLength)
            output.write(byteArrayOf(0x01, 0x00))
            output.flush()
            val header = readExact(input, 4)
            val host = when (header[3].toInt() and 0xff) {
                0x03 -> {
                    val length = input.read()
                    readExact(input, length).toString(Charsets.US_ASCII)
                }
                0x01 -> InetAddress.getByAddress(readExact(input, 4)).hostAddress.orEmpty()
                0x04 -> InetAddress.getByAddress(readExact(input, 16)).hostAddress.orEmpty()
                else -> error("Unsupported SOCKS address type in test server.")
            }
            readExact(input, 2)
            hosts.add(host)
            recorded.countDown()
            output.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, 0x23, 0x28))
            output.flush()
        }

        override fun close() {
            closed = true
            server.close()
        }
    }
}
