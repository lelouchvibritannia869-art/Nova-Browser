package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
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
                val localPort = relay.start()
                assertTrue(relay.activateSiteForUri("http://$onionHost/"))
                connectThroughRelay(localPort, onionHost)
                assertTrue(tor.awaitDestination(onionHost))
            }
        }
    }

    @Test
    fun daemonLossRejectsNewGuestConnectionsUntilTorReadinessReturns() {
        val ready = AtomicBoolean(true)
        val destination = "after-recovery.example.onion"
        RecordingTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { ready.get() }.use { relay ->
                val localPort = relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com/"))
                ready.set(false)
                assertLocalConnectionClosed(localPort)

                ready.set(true)
                connectThroughRelay(localPort, destination)
                assertTrue(tor.awaitDestination(destination))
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
            "network.proxy.socks_remote_dns: true",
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

    private fun connectThroughRelay(port: Int, destination: String) {
        Socket().use { socket ->
            socket.connect(java.net.InetSocketAddress("127.0.0.1", port), 2_000)
            socket.soTimeout = 3_000
            val input = socket.getInputStream()
            val output = socket.getOutputStream()
            output.write(byteArrayOf(0x05, 0x01, 0x00))
            output.flush()
            assertEquals(0x05, input.read())
            assertEquals(0x00, input.read())
            val host = destination.toByteArray(Charsets.US_ASCII)
            output.write(byteArrayOf(0x05, 0x01, 0x00, 0x03, host.size.toByte()))
            output.write(host)
            output.write(byteArrayOf(0x01, 0xbb.toByte()))
            output.flush()
            val reply = readExact(input, 10)
            assertEquals(0x05, reply[0].toInt() and 0xff)
            assertEquals(0x00, reply[1].toInt() and 0xff)
        }
    }

    private fun assertLocalConnectionClosed(port: Int) {
        Socket().use { socket ->
            socket.connect(java.net.InetSocketAddress("127.0.0.1", port), 2_000)
            socket.soTimeout = 2_000
            val closedByPeer = try {
                socket.getOutputStream().write(byteArrayOf(0x05, 0x01, 0x00))
                socket.getInputStream().read() == -1
            } catch (_: java.net.SocketException) {
                true
            }
            assertTrue("Relay must close the rejected connection", closedByPeer)
        }
    }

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
