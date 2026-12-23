package com.nova.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.io.EOFException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class GuestTorIsolationRelayTest {
    @Test
    fun thirdPartyResourcesUseTopLevelSiteIdentityAndUnrelatedSitesDoNot() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val localPort = relay.start()
                assertTrue(relay.activateSiteForUri("https://www.example.co.uk"))
                socksConnect(localPort, "cdn.unrelated-assets.net")
                socksConnect(localPort, "images.another-cdn.org")

                assertTrue(relay.activateSiteForUri("https://login.other.com/account"))
                socksConnect(localPort, "tracker.shared-vendor.net")

                awaitRecords(tor, 3)
                val first = tor.records[0]
                val second = tor.records[1]
                val third = tor.records[2]
                assertNotEquals("example.co.uk", first.username)
                assertEquals(first.username, second.username)
                assertEquals(first.password, second.password)
                assertEquals("cdn.unrelated-assets.net", first.destinationHost)
                assertEquals("images.another-cdn.org", second.destinationHost)
                assertNotEquals(first.username, third.username)
                assertEquals(first.password, third.password)
            }
        }
    }

    @Test
    fun ipv4AndIpv6DestinationsAreForwardedToTorWithoutLocalDnsResolution() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val localPort = relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                socksConnectAddress(localPort, 0x01, byteArrayOf(192.toByte(), 0, 2, 10))
                socksConnectAddress(
                    localPort,
                    0x04,
                    byteArrayOf(
                        0x20,
                        0x01,
                        0x0d,
                        0xb8.toByte(),
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        1,
                    ),
                )
                awaitRecords(tor, 2)
                assertEquals("192.0.2.10", tor.records[0].destinationHost)
                assertEquals("2001:db8:0:0:0:0:0:1", tor.records[1].destinationHost)
            }
        }
    }

    @Test
    fun udpAssociateAndBindAreRejectedWithoutOpeningTorConnections() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val localPort = relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                assertUnsupportedCommand(localPort, 0x02)
                assertUnsupportedCommand(localPort, 0x03)
                assertEquals(0, tor.records.size)
            }
        }
    }

    @Test
    fun identityRotationChangesCredentialsForTheSameSite() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val localPort = relay.start()
                assertTrue(relay.activateSiteForUri("https://www.example.com"))
                socksConnect(localPort, "example.com")
                awaitRecords(tor, 1)
                val before = tor.records[0]

                assertTrue(relay.rotateIdentity())
                socksConnect(localPort, "static.example.com")
                awaitRecords(tor, 2)
                val after = tor.records[1]
                assertNotEquals(before.username, after.username)
                assertNotEquals(before.password, after.password)
            }
        }
    }

    @Test
    fun siteSwitchAndIdentityRotationCloseExistingTunnels() {
        FakeTorSocksServer(holdOpen = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val localPort = relay.start()
                assertTrue(relay.activateSiteForUri("https://first.example.com"))
                val firstTunnel = openSocksTunnel(localPort, "cdn.first-party.net")
                awaitRecords(tor, 1)
                assertTrue(relay.activateSiteForUri("https://second.example.org"))
                assertEquals(-1, firstTunnel.getInputStream().read())
                firstTunnel.close()

                val secondTunnel = openSocksTunnel(localPort, "assets.second-party.net")
                awaitRecords(tor, 2)
                relay.rotateIdentity()
                assertEquals(-1, secondTunnel.getInputStream().read())
                secondTunnel.close()
            }
        }
    }

    @Test
    fun longLivedTunnelsDoNotStarveNewHandshakeConnections() {
        FakeTorSocksServer(holdOpen = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val localPort = relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                val tunnels = mutableListOf<Socket>()
                try {
                    repeat(24) { index ->
                        tunnels += openSocksTunnel(localPort, "asset$index.example.net")
                    }
                    awaitRecords(tor, 24)
                    val admittedTunnel = tunnels.last()
                    val probe = "payload-after-late-handshake".toByteArray(StandardCharsets.US_ASCII)
                    admittedTunnel.getOutputStream().write(probe)
                    admittedTunnel.getOutputStream().flush()
                    assertEquals(probe.toList(), readExact(admittedTunnel.getInputStream(), probe.size).toList())
                    assertSocksConnectionRejected(localPort, "overflow.example.net")
                    assertEquals(24, tor.records.size)
                } finally {
                    tunnels.forEach { runCatching { it.close() } }
                }
            }
        }
    }

    @Test
    fun relayAcceptsSuccessfulTorReplyWithZeroBoundAddressAndPort() {
        FakeTorSocksServer(zeroBoundReply = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val localPort = relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                socksConnect(localPort, "zero-bound.example")
                awaitRecords(tor, 1)
            }
        }
    }

    @Test
    fun concurrentConnectionsKeepTheSameActiveSiteIdentity() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val localPort = relay.start()
                assertTrue(relay.activateSiteForUri("https://shop.example.co.uk"))
                val pool = Executors.newFixedThreadPool(8)
                try {
                    val futures = (0 until 8).map { index ->
                        pool.submit { socksConnect(localPort, "asset$index.cdn.test") }
                    }
                    futures.forEach { it.get(5, TimeUnit.SECONDS) }
                } finally {
                    pool.shutdownNow()
                }
                awaitRecords(tor, 8)
                assertEquals(1, tor.records.map { it.username }.distinct().size)
                assertEquals(1, tor.records.map { it.password }.distinct().size)
            }
        }
    }

    @Test
    fun identityRotationReportsFailureAfterRelayClose() {
        FakeTorSocksServer().use { tor ->
            val relay = GuestTorIsolationRelay(tor.port) { true }
            relay.start()
            relay.close()
            assertFalse(relay.rotateIdentity())
        }
    }

    @Test
    fun closeBeforeStartIsIdempotentAndPreventsRestart() {
        FakeTorSocksServer().use { tor ->
            val relay = GuestTorIsolationRelay(tor.port) { true }
            relay.close()
            relay.close()
            var rejected = false
            try {
                relay.start()
            } catch (_: IllegalStateException) {
                rejected = true
            }
            assertTrue(rejected)
        }
    }

    @Test
    fun aboutBlankKeepsItsInheritedTopLevelSiteIdentity() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://www.example.com"))
                assertTrue(relay.activateSiteForUri("about:blank"))
                assertEquals("example.com", relay.activeSiteForTests())
            }
        }
    }

    @Test
    fun relayRejectsRequestsUntilAWebSiteIsActiveAndTorIsReady() {
        FakeTorSocksServer().use { tor ->
            var ready = true
            GuestTorIsolationRelay(tor.port) { ready }.use { relay ->
                val localPort = relay.start()
                assertSocketClosed(localPort)
                ready = true
                assertTrue(relay.activateSiteForUri("https://example.com"))
                ready = false
                assertSocketClosed(localPort)
            }
        }
    }

    private fun assertSocketClosed(port: Int) {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), 1_000)
            socket.soTimeout = 1_000
            val closedByPeer = try {
                socket.getOutputStream().write(byteArrayOf(0x05, 0x01, 0x00))
                socket.getInputStream().read() == -1
            } catch (_: java.net.SocketException) {
                true
            }
            assertTrue("Relay must close the rejected connection", closedByPeer)
        }
    }

    private fun socksConnect(relayPort: Int, destinationHost: String) {
        openSocksTunnel(relayPort, destinationHost).use { }
    }

    private fun openSocksTunnel(relayPort: Int, destinationHost: String): Socket {
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress("127.0.0.1", relayPort), 2_000)
            socket.soTimeout = 3_000
            val input = socket.getInputStream()
            val output = socket.getOutputStream()
            output.write(byteArrayOf(0x05, 0x01, 0x00))
            output.flush()
            assertEquals(0x05, input.read())
            assertEquals(0x00, input.read())
            val host = destinationHost.toByteArray(StandardCharsets.US_ASCII)
            require(host.size in 1..255)
            output.write(byteArrayOf(0x05, 0x01, 0x00, 0x03, host.size.toByte()))
            output.write(host)
            output.write(byteArrayOf(0x01, 0xbb.toByte()))
            output.flush()
            val reply = readExact(input, 4)
            assertEquals(0x05, reply[0].toInt() and 0xff)
            assertEquals(0x00, reply[1].toInt() and 0xff)
            when (reply[3].toInt() and 0xff) {
                0x01 -> readExact(input, 4)
                0x03 -> readExact(input, (input.read().also { assertTrue(it > 0) }))
                0x04 -> readExact(input, 16)
                else -> throw AssertionError("Invalid SOCKS reply address type")
            }
            readExact(input, 2)
            return socket
        } catch (error: Throwable) {
            runCatching { socket.close() }
            throw error
        }
    }

    private fun assertSocksConnectionRejected(relayPort: Int, destinationHost: String) {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", relayPort), 2_000)
            socket.soTimeout = 3_000
            val input = socket.getInputStream()
            val output = socket.getOutputStream()
            output.write(byteArrayOf(0x05, 0x01, 0x00))
            output.flush()
            assertEquals(0x05, input.read())
            assertEquals(0x00, input.read())
            val host = destinationHost.toByteArray(StandardCharsets.US_ASCII)
            output.write(byteArrayOf(0x05, 0x01, 0x00, 0x03, host.size.toByte()))
            output.write(host)
            output.write(byteArrayOf(0x01, 0xbb.toByte()))
            output.flush()
            val reply = readExact(input, 4)
            assertEquals(0x05, reply[0].toInt() and 0xff)
            assertEquals(0x01, reply[1].toInt() and 0xff)
        }
    }

    private fun socksConnectAddress(relayPort: Int, addressType: Int, address: ByteArray) {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", relayPort), 2_000)
            socket.soTimeout = 3_000
            val input = socket.getInputStream()
            val output = socket.getOutputStream()
            output.write(byteArrayOf(0x05, 0x01, 0x00))
            output.flush()
            assertEquals(0x05, input.read())
            assertEquals(0x00, input.read())
            output.write(byteArrayOf(0x05, 0x01, 0x00, addressType.toByte()))
            output.write(address)
            output.write(byteArrayOf(0x01, 0xbb.toByte()))
            output.flush()
            val reply = readExact(input, 4)
            assertEquals(0x00, reply[1].toInt() and 0xff)
            when (reply[3].toInt() and 0xff) {
                0x01 -> readExact(input, 4)
                0x03 -> readExact(input, input.read())
                0x04 -> readExact(input, 16)
                else -> throw AssertionError("Invalid SOCKS reply address type")
            }
            readExact(input, 2)
        }
    }

    private fun assertUnsupportedCommand(relayPort: Int, command: Int) {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", relayPort), 2_000)
            socket.soTimeout = 2_000
            val input = socket.getInputStream()
            val output = socket.getOutputStream()
            output.write(byteArrayOf(0x05, 0x01, 0x00))
            output.flush()
            assertEquals(0x05, input.read())
            assertEquals(0x00, input.read())
            output.write(byteArrayOf(0x05, command.toByte(), 0x00, 0x01, 127, 0, 0, 1, 0x01, 0xbb.toByte()))
            output.flush()
            val reply = readExact(input, 2)
            assertEquals(0x05, reply[0].toInt() and 0xff)
            assertEquals(0x07, reply[1].toInt() and 0xff)
        }
    }

    private fun readExact(input: java.io.InputStream, size: Int): ByteArray {
        val result = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val count = input.read(result, offset, size - offset)
            if (count < 0) throw EOFException("Unexpected EOF")
            offset += count
        }
        return result
    }

    private fun awaitRecords(server: FakeTorSocksServer, expected: Int) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (server.records.size < expected && System.nanoTime() < deadline) Thread.sleep(10)
        assertTrue("Expected $expected SOCKS records; got ${server.records.size}", server.records.size >= expected)
        server.failure.get()?.let { throw AssertionError("Fake Tor SOCKS server failed", it) }
    }

    private class FakeTorSocksServer(
        private val holdOpen: Boolean = false,
        private val zeroBoundReply: Boolean = false,
    ) : Closeable {
        data class Record(val username: String, val password: String, val destinationHost: String)

        private val server = ServerSocket(0)
        private val workers = Executors.newCachedThreadPool()
        val records = CopyOnWriteArrayList<Record>()
        val failure = AtomicReference<Throwable?>()
        private val acceptThread = Thread {
            while (!server.isClosed) {
                try {
                    val socket = server.accept()
                    workers.execute { handle(socket) }
                } catch (_: Exception) {
                    if (!server.isClosed) failure.compareAndSet(null, IllegalStateException("Accept failed"))
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
        val port: Int get() = server.localPort

        private fun handle(socket: Socket) {
            socket.use {
                try {
                    socket.soTimeout = 3_000
                    val input = socket.getInputStream()
                    val output = socket.getOutputStream()
                    assertEquals(0x05, input.read())
                    assertEquals(0x01, input.read())
                    assertEquals(0x02, input.read())
                    output.write(byteArrayOf(0x05, 0x02))
                    output.flush()
                    assertEquals(0x01, input.read())
                    val username = readExact(input, input.read()).toString(StandardCharsets.UTF_8)
                    val password = readExact(input, input.read()).toString(StandardCharsets.UTF_8)
                    output.write(byteArrayOf(0x01, 0x00))
                    output.flush()
                    val header = readExact(input, 4)
                    assertEquals(0x05, header[0].toInt() and 0xff)
                    assertEquals(0x01, header[1].toInt() and 0xff)
                    val host = when (header[3].toInt() and 0xff) {
                        0x01 -> readExact(input, 4).joinToString(".") { it.toInt().and(0xff).toString() }
                        0x03 -> readExact(input, input.read()).toString(StandardCharsets.US_ASCII)
                        0x04 -> {
                            val bytes = readExact(input, 16)
                            (0 until 16 step 2).joinToString(":") { index ->
                                val high = bytes[index].toInt() and 0xff
                                val low = bytes[index + 1].toInt() and 0xff
                                ((high shl 8) or low).toString(16)
                            }
                        }
                        else -> throw IllegalStateException("Invalid request address type")
                    }
                    readExact(input, 2)
                    records.add(Record(username, password, host))
                    output.write(
                        if (zeroBoundReply) byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0)
                        else byteArrayOf(0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, 0x01, 0xbb.toByte())
                    )
                    output.flush()
                    if (holdOpen) {
                        val buffer = ByteArray(256)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            output.flush()
                        }
                    }
                } catch (error: Throwable) {
                    failure.compareAndSet(null, error)
                }
            }
        }

        private fun readExact(input: java.io.InputStream, size: Int): ByteArray {
            require(size in 1..65_535)
            val bytes = ByteArray(size)
            var offset = 0
            while (offset < size) {
                val count = input.read(bytes, offset, size - offset)
                if (count < 0) throw EOFException("Fake Tor SOCKS peer closed during handshake")
                offset += count
            }
            return bytes
        }

        override fun close() {
            runCatching { server.close() }
            workers.shutdownNow()
            runCatching { acceptThread.join(500) }
        }
    }
}
