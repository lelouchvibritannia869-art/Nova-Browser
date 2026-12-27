package com.nova.browser.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class GuestTorIsolationRelayTest {
    @Test
    fun destinationPolicyRejectsNonPublicLiteralsAndAmbiguousLocalNames() {
        val rejected = listOf(
            "0.0.0.0", "0.1.2.3", "10.1.2.3", "127.0.0.1", "172.16.0.1", "172.31.255.254",
            "192.168.1.1", "169.254.10.20", "100.64.0.1", "224.0.0.1", "239.255.255.255",
            "255.255.255.255", "::", "::1", "fc00::1", "fd12:3456::1", "fe80::1", "fec0::1", "ff02::1",
            "::ffff:127.0.0.1", "::ffff:192.168.1.1", "::127.0.0.1",
            "127.1", "0177.0.0.1", "0x7f000001", "999.1.1.1", "bad..example", "-bad.example",
            "bad_name.example", "localhost", "printer.local", "host.localdomain", "example.com..",
        )
        rejected.forEach { host ->
            assertEquals("Must reject unsafe destination: $host", null, GuestTorDestinationPolicy.canonicalize(host))
        }
        assertEquals("192.0.2.10", GuestTorDestinationPolicy.canonicalize("::ffff:192.0.2.10"))
        assertEquals("2001:db8:0:0:0:0:0:1", GuestTorDestinationPolicy.canonicalize("2001:db8::1"))
        assertEquals("xn--bcher-kva.example", GuestTorDestinationPolicy.canonicalize("xn--bcher-kva.example"))
        assertEquals("example.com", GuestTorDestinationPolicy.canonicalize("EXAMPLE.COM."))
    }

    @Test
    fun httpAndConnectRejectLocalAndMalformedDestinationsBeforeTor() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val port = relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                val credentials = requireNotNull(relay.clientCredentialsOrNull())
                listOf(
                    "127.0.0.1:443", "0.0.0.0:443", "10.0.0.1:443", "172.16.1.1:443", "192.168.1.1:443",
                    "169.254.1.1:443", "224.0.0.1:443", "[::]:443", "[::1]:443", "[fc00::1]:443",
                    "[fe80::1]:443", "[ff02::1]:443", "[::ffff:127.0.0.1]:443", "127.1:443",
                    "0177.0.0.1:443", "bad..example:443", "localhost:443",
                ).forEach { authority -> assertProxyStatus(port, credentials, 400, target = authority) }
                val token = Base64.getEncoder().encodeToString(
                    "${credentials.username}:${credentials.password}".toByteArray(StandardCharsets.US_ASCII),
                )
                Socket().use { socket ->
                    socket.connect(InetSocketAddress("127.0.0.1", port), 2_000)
                    socket.soTimeout = 3_000
                    val request = """
                        GET http://127.0.0.1/private HTTP/1.1
                        Host: 127.0.0.1
                        Proxy-Authorization: Basic $token
                    """.trimIndent().replace("\n", "\r\n") + "\r\n\r\n"
                    socket.getOutputStream().write(request.toByteArray(StandardCharsets.US_ASCII))
                    socket.getOutputStream().flush()
                    assertTrue(readHttpHeader(socket.getInputStream()).startsWith("HTTP/1.1 400"))
                }
                assertTrue("Unsafe destinations must never reach Tor SOCKS", tor.records.isEmpty())
            }
        }
    }

    @Test
    fun mappedPublicIpv4IsNormalizedAndRemoteDnsUsesSocksDomainAddress() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                openConnect(relay, "[::ffff:192.0.2.10]:443").use { }
                openConnect(relay, "remote-dns-only.example:443").use { }
                awaitRecords(tor, 2)
                assertEquals("192.0.2.10", tor.records[0].destinationHost)
                assertEquals(0x01, tor.records[0].destinationAddressType)
                assertEquals("remote-dns-only.example", tor.records[1].destinationHost)
                assertEquals(0x03, tor.records[1].destinationAddressType)
            }
        }
    }

    @Test
    fun proxyCredentialDiagnosticsAreRedactedAndLifecycleRevokesIssuedValues() {
        FakeTorSocksServer().use { tor ->
            val relay = GuestTorIsolationRelay(tor.port) { true }
            relay.start()
            val credentials = requireNotNull(relay.clientCredentialsOrNull())
            val rendered = credentials.toString()
            assertFalse(rendered.contains(credentials.username))
            assertFalse(rendered.contains(credentials.password))
            assertTrue(rendered.contains("redacted", ignoreCase = true))
            relay.close()
            assertEquals(null, relay.clientCredentialsOrNull())
            assertEquals(0, tor.records.size)
        }
    }

    @Test
    fun tunnelPreservesFragmentedBytesAndSupportsClientHalfClose() {
        FakeTorSocksServer(holdOpen = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                val tunnel = openConnect(relay, "fragmented-transfer.example:443")
                val payload = ByteArray(128 * 1024) { index -> ((index * 31) and 0xff).toByte() }
                try {
                    var offset = 0
                    while (offset < payload.size) {
                        val count = minOf(997, payload.size - offset)
                        tunnel.getOutputStream().write(payload, offset, count)
                        tunnel.getOutputStream().flush()
                        offset += count
                    }
                    tunnel.shutdownOutput()
                    val echoed = tunnel.getInputStream().readBytes()
                    assertArrayEquals("Fragmented tunnel bytes must remain byte-for-byte intact", payload, echoed)
                } finally {
                    runCatching { tunnel.close() }
                }
                awaitTunnelCleanup(relay)
            }
        }
    }

    @Test
    fun upstreamResetAndClientDisconnectReleaseTunnelReservations() {
        FakeTorSocksServer(resetAfterHandshake = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                val tunnel = openConnect(relay, "reset-upstream.example:443")
                try {
                    runCatching { tunnel.getInputStream().read() }
                } finally {
                    tunnel.close()
                }
                awaitTunnelCleanup(relay)
            }
        }
        FakeTorSocksServer(holdOpen = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                val tunnel = openConnect(relay, "client-disconnect.example:443")
                tunnel.getOutputStream().write("before-disconnect".toByteArray(StandardCharsets.US_ASCII))
                tunnel.close()
                awaitTunnelCleanup(relay)
            }
        }
    }

    @Test
    fun relayCloseCancelsActiveTransferAndReleasesAllTunnelResources() {
        FakeTorSocksServer(holdOpen = true).use { tor ->
            val relay = GuestTorIsolationRelay(tor.port) { true }
            relay.start()
            assertTrue(relay.activateSiteForUri("https://example.com"))
            val tunnels = (0 until 8).map { index ->
                openConnect(relay, "cancelled-$index.example:443")
            }
            tunnels.forEach { tunnel ->
                tunnel.getOutputStream().write("active".toByteArray(StandardCharsets.US_ASCII))
            }
            val closers = tunnels.map { tunnel ->
                Thread { runCatching { tunnel.close() } }.apply {
                    isDaemon = true
                    start()
                }
            }
            relay.close()
            closers.forEach { it.join(2_000) }
            assertTrue("Concurrent tunnel closers must terminate", closers.none { it.isAlive })
            assertEquals(0, relay.activeTunnelReservationsForTests())
            assertEquals(0, relay.activeTunnelReleaseCallbacksForTests())
            assertEquals(null, relay.clientCredentialsOrNull())
        }
    }

    @Test
    fun boundedWriteDeadlineClosesAStalledUpstreamWithoutLeakingPermits() {
        FakeTorSocksServer(stallTunnelRead = true).use { tor ->
            GuestTorIsolationRelay(tor.port, 300L) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                val tunnel = openConnect(relay, "stalled-write.example:443")
                val writer = Thread {
                    runCatching { tunnel.getOutputStream().write(ByteArray(24 * 1024 * 1024) { 0x5a }) }
                }.apply {
                    isDaemon = true
                    start()
                }
                try {
                    writer.join(5_000)
                    assertFalse("Stalled upstream must unblock the client writer", writer.isAlive)
                    runCatching { tunnel.getInputStream().read() }
                } finally {
                    tunnel.close()
                }
                awaitTunnelCleanup(relay)
            }
        }
    }

    @Test
    fun excessBytesAfterDeclaredHttpBodyAreNeverForwarded() {
        FakeTorSocksServer(holdOpen = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("http://example.com"))
                val credentials = requireNotNull(relay.clientCredentialsOrNull())
                val token = Base64.getEncoder().encodeToString(
                    "${credentials.username}:${credentials.password}".toByteArray(StandardCharsets.US_ASCII),
                )
                Socket().use { socket ->
                    socket.connect(InetSocketAddress("127.0.0.1", relay.localPort), 2_000)
                    socket.soTimeout = 5_000
                    val request = """
                        POST http://example.com/upload HTTP/1.1
                        Host: example.com
                        Content-Length: 3
                        Proxy-Authorization: Basic $token

                        abcMUST-NOT-FORWARD
                    """.trimIndent().replace("\n", "\r\n").removeSuffix("\r\n")
                    socket.getOutputStream().write(request.toByteArray(StandardCharsets.US_ASCII))
                    socket.getOutputStream().flush()
                    val echoed = readHttpHeader(socket.getInputStream()) +
                        String(socket.getInputStream().readBytes(), StandardCharsets.ISO_8859_1)
                    assertTrue(echoed.contains("abc"))
                    assertFalse("Bytes after Content-Length must not reach Tor", echoed.contains("MUST-NOT-FORWARD"))
                }
                awaitRecords(tor, 1)
                awaitTunnelCleanup(relay)
            }
        }
    }

    @Test
    fun interruptedTunnelWriterIsUnblockedByRelayCancellation() {
        FakeTorSocksServer(stallTunnelRead = true).use { tor ->
            val relay = GuestTorIsolationRelay(tor.port, 500L) { true }
            relay.start()
            assertTrue(relay.activateSiteForUri("https://example.com"))
            val tunnel = openConnect(relay, "interrupted-transfer.example:443")
            val writer = Thread {
                runCatching { tunnel.getOutputStream().write(ByteArray(16 * 1024 * 1024) { 0x33 }) }
            }.apply {
                isDaemon = true
                start()
            }
            writer.interrupt()
            relay.close()
            writer.join(4_000)
            tunnel.close()
            assertFalse("Relay shutdown must unblock the interrupted transfer worker", writer.isAlive)
            assertEquals(0, relay.activeTunnelReservationsForTests())
            assertEquals(0, relay.activeTunnelReleaseCallbacksForTests())
        }
    }

    @Test
    fun readPollingTimeoutDoesNotDropAnOtherwiseHealthyIdleTunnel() {
        FakeTorSocksServer(holdOpen = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                val tunnel = openConnect(relay, "idle-read.example:443")
                try {
                    Thread.sleep(1_250)
                    val bytes = "still-alive".toByteArray(StandardCharsets.US_ASCII)
                    tunnel.getOutputStream().write(bytes)
                    tunnel.getOutputStream().flush()
                    val echoed = ByteArray(bytes.size)
                    var offset = 0
                    while (offset < echoed.size) {
                        val count = tunnel.getInputStream().read(echoed, offset, echoed.size - offset)
                        if (count < 0) throw EOFException("Tunnel closed after a read poll timeout.")
                        offset += count
                    }
                    assertArrayEquals(bytes, echoed)
                } finally {
                    tunnel.close()
                }
                awaitTunnelCleanup(relay)
            }
        }
    }

    @Test
    fun relayBindsOnlyToLoopbackOnAnEphemeralPort() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val port = relay.start()
                assertTrue(port in 1..65_535)
                assertEquals(port, relay.localPort)
                assertEquals("127.0.0.1", relay.listenerAddressForTests())
            }
        }
    }

    @Test
    fun concurrentStartRequestsCreateOnlyOneRelayListener() {
        FakeTorSocksServer().use { tor ->
            val relay = GuestTorIsolationRelay(tor.port) { true }
            val start = CountDownLatch(1)
            val successfulStarts = java.util.concurrent.atomic.AtomicInteger()
            val workers = (1..8).map {
                Thread {
                    start.await()
                    runCatching { relay.start() }.onSuccess { successfulStarts.incrementAndGet() }
                }.apply { start() }
            }
            start.countDown()
            workers.forEach { it.join(5_000) }
            try {
                assertFalse(workers.any { it.isAlive })
                assertEquals(1, successfulStarts.get())
                assertTrue(relay.localPort in 1..65_535)
                assertEquals("127.0.0.1", relay.listenerAddressForTests())
            } finally {
                relay.close()
            }
            assertEquals(0, relay.localPort)
        }
    }

    @Test
    fun authenticatedProxyUsesDestinationSiteIdentityForThirdPartyResources() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://www.example.co.uk"))
                openConnect(relay, "cdn.unrelated-assets.net:443").use { }
                openConnect(relay, "images.another-cdn.org:443").use { }
                assertTrue(relay.activateSiteForUri("https://login.other.com/account"))
                openConnect(relay, "tracker.shared-vendor.net:443").use { }
                awaitRecords(tor, 3)
                val first = tor.records[0]
                val second = tor.records[1]
                val third = tor.records[2]
                assertNotEquals("example.co.uk", first.username)
                assertNotEquals(first.username, second.username)
                assertNotEquals(second.username, third.username)
                assertEquals(first.password, second.password)
                assertEquals(second.password, third.password)
                assertEquals("cdn.unrelated-assets.net", first.destinationHost)
                assertEquals("images.another-cdn.org", second.destinationHost)
            }
        }
    }

    @Test
    fun missingAndIncorrectProxyCredentialsAreRejectedBeforeTor() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val port = relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                assertProxyRejected(port, null)
                assertProxyRejected(port, GuestTorProxyCredentials("wrong-user", "wrong-password"))
                assertEquals(0, tor.records.size)
                assertEquals(0, relay.activeTunnelReservationsForTests())
                assertEquals(0, relay.activeTunnelReleaseCallbacksForTests())
            }
        }
    }

    @Test
    fun newIdentityRotatesRsaBootstrapAndInvalidatesOldProxyCredentials() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val port = relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                val oldCredentials = requireNotNull(relay.clientCredentialsOrNull())
                assertTrue(relay.rotateIdentity())
                val newCredentials = requireNotNull(relay.clientCredentialsOrNull())
                assertNotEquals(oldCredentials.username, newCredentials.username)
                assertNotEquals(oldCredentials.password, newCredentials.password)
                assertProxyRejected(port, oldCredentials)
                assertEquals(0, tor.records.size)
            }
        }
    }

    @Test
    fun proxyCredentialsAreUniquePerGuestSessionAndUnavailableAfterClose() {
        FakeTorSocksServer().use { tor ->
            val first = GuestTorIsolationRelay(tor.port) { true }
            val second = GuestTorIsolationRelay(tor.port) { true }
            try {
                first.start()
                second.start()
                val firstCredentials = requireNotNull(first.clientCredentialsOrNull())
                val secondCredentials = requireNotNull(second.clientCredentialsOrNull())
                assertNotEquals(firstCredentials.username, secondCredentials.username)
                assertNotEquals(firstCredentials.password, secondCredentials.password)
                first.close()
                assertEquals(null, first.clientCredentialsOrNull())
            } finally {
                first.close()
                second.close()
            }
        }
    }

    @Test
    fun ipv4AndIpv6DestinationsAreForwardedToTorWithoutLocalDnsResolution() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                openConnect(relay, "192.0.2.10:443").use { }
                openConnect(relay, "[2001:db8::1]:443").use { }
                openConnect(relay, "xn--bcher-kva.example:443").use { }
                awaitRecords(tor, 3)
                assertEquals("192.0.2.10", tor.records[0].destinationHost)
                assertEquals(0x01, tor.records[0].destinationCommand)
                assertEquals(0x01, tor.records[0].destinationAddressType)
                assertEquals("2001:db8:0:0:0:0:0:1", tor.records[1].destinationHost)
                assertEquals(0x01, tor.records[1].destinationCommand)
                assertEquals(0x04, tor.records[1].destinationAddressType)
                assertEquals("xn--bcher-kva.example", tor.records[2].destinationHost)
                assertEquals(0x01, tor.records[2].destinationCommand)
                assertEquals(0x03, tor.records[2].destinationAddressType)
            }
        }
    }

    @Test
    fun torSocksNegotiationRejectsWrongVersionAndUnsupportedAuthenticationMethod() {
        listOf(
            FakeTorSocksServer(methodVersion = 4),
            FakeTorSocksServer(selectedMethod = 0),
        ).forEach { tor ->
            tor.use {
                GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                    val port = relay.start()
                    assertTrue(relay.activateSiteForUri("https://example.com"))
                    val credentials = requireNotNull(relay.clientCredentialsOrNull())
                    assertProxyStatus(port, credentials, 502)
                    assertTrue(tor.records.isEmpty())
                }
            }
        }
    }

    @Test
    fun torSocksUsernamePasswordAuthenticationFailureIsFailClosed() {
        FakeTorSocksServer(authStatus = 1).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val port = relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                val credentials = requireNotNull(relay.clientCredentialsOrNull())
                assertProxyStatus(port, credentials, 502)
                assertTrue(tor.records.isEmpty())
            }
        }
    }

    @Test
    fun torDnsFailureIsReturnedAsBadGatewayWithoutDirectFallback() {
        FakeTorSocksServer(replyCode = 4).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val port = relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                val credentials = requireNotNull(relay.clientCredentialsOrNull())
                assertProxyStatus(port, credentials, 502, target = "unresolvable.invalid:443")
                awaitRecords(tor, 1)
                assertEquals("unresolvable.invalid", tor.records.single().destinationHost)
                assertEquals(0x03, tor.records.single().destinationAddressType)
            }
        }
    }

    @Test
    fun malformedTorSocksReplyAndUnknownReplyCodeAreRejected() {
        listOf(
            FakeTorSocksServer(replyAddressType = 5),
            FakeTorSocksServer(replyCode = 9),
        ).forEach { tor ->
            tor.use {
                GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                    val port = relay.start()
                    assertTrue(relay.activateSiteForUri("https://example.com"))
                    val credentials = requireNotNull(relay.clientCredentialsOrNull())
                    assertProxyStatus(port, credentials, 502)
                }
            }
        }
    }

    @Test
    fun ordinaryHttpProxyRequestsAreConvertedToOriginFormAndProxyAuthIsStripped() {
        FakeTorSocksServer(holdOpen = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val port = relay.start()
                assertTrue(relay.activateSiteForUri("http://example.com"))
                val credentials = requireNotNull(relay.clientCredentialsOrNull())
                Socket().use { socket ->
                    socket.connect(InetSocketAddress("127.0.0.1", port), 2_000)
                    socket.soTimeout = 3_000
                    val token = Base64.getEncoder().encodeToString(
                        "${credentials.username}:${credentials.password}".toByteArray(StandardCharsets.US_ASCII),
                    )
                    socket.getOutputStream().write(
                        ("GET http://example.com/path?q=1 HTTP/1.1\r\nHost: example.com\r\nConnection: X-Internal, keep-alive\r\nX-Internal: must-not-forward\r\n" +
                            "Proxy-Authorization: Basic $token\r\nProxy-Connection: keep-alive\r\n\r\n")
                            .toByteArray(StandardCharsets.ISO_8859_1),
                    )
                    socket.getOutputStream().flush()
                    val forwarded = readHttpHeader(socket.getInputStream())
                    assertTrue(forwarded.startsWith("GET /path?q=1 HTTP/1.1\r\n"))
                    assertTrue(forwarded.contains("Host: example.com"))
                    assertFalse(forwarded.contains("Proxy-Authorization"))
                    assertFalse(forwarded.contains("Proxy-Connection"))
                    assertFalse(forwarded.contains("X-Internal"))
                    assertTrue(forwarded.contains("Connection: close"))
                }
                awaitRecords(tor, 1)
                assertEquals("example.com", tor.records.single().destinationHost)
            }
        }
    }


    @Test
    fun absoluteFormHostMustMatchTargetAndHttp11MustIncludeHost() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val port = relay.start()
                assertTrue(relay.activateSiteForUri("http://example.com"))
                val credentials = requireNotNull(relay.clientCredentialsOrNull())
                val token = Base64.getEncoder().encodeToString(
                    "${credentials.username}:${credentials.password}".toByteArray(StandardCharsets.US_ASCII),
                )
                val requests = listOf(
                    "GET http://example.com/path HTTP/1.1\r\nHost: attacker.example\r\n",
                    "GET http://example.com/path HTTP/1.1\r\n",
                )
                requests.forEach { headers ->
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress("127.0.0.1", port), 2_000)
                        socket.soTimeout = 3_000
                        socket.getOutputStream().write(
                            (headers + "Proxy-Authorization: Basic $token\r\n\r\n")
                                .toByteArray(StandardCharsets.ISO_8859_1),
                        )
                        socket.getOutputStream().flush()
                        assertTrue(readHttpHeader(socket.getInputStream()).startsWith("HTTP/1.1 400"))
                    }
                }
                assertEquals(0, tor.records.size)
            }
        }
    }

    @Test
    fun connectHostHeaderMustIncludeTheSameExplicitPortAsTheTarget() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val port = relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                val credentials = requireNotNull(relay.clientCredentialsOrNull())
                val token = Base64.getEncoder().encodeToString(
                    "${credentials.username}:${credentials.password}".toByteArray(StandardCharsets.US_ASCII),
                )
                val requests = listOf(
                    "Host: example.com",
                    "Host: example.com:80",
                    "Host: attacker.example:443",
                )
                requests.forEach { host ->
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress("127.0.0.1", port), 2_000)
                        socket.soTimeout = 3_000
                        socket.getOutputStream().write(
                            ("CONNECT example.com:443 HTTP/1.1\r\n$host\r\n" +
                                "Proxy-Authorization: Basic $token\r\n\r\n")
                                .toByteArray(StandardCharsets.ISO_8859_1),
                        )
                        socket.getOutputStream().flush()
                        assertTrue(readHttpHeader(socket.getInputStream()).startsWith("HTTP/1.1 400"))
                    }
                }
                assertEquals(0, tor.records.size)
            }
        }
    }

    @Test
    fun websocketUpgradeIsOnlyUnboundedForGetHttp11Requests() {
        FakeTorSocksServer(holdOpen = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("http://example.com"))
                val rejected = proxyHttpExchange(
                    relay,
                    "POST http://example.com/socket HTTP/1.1",
                    "Host: example.com\r\nContent-Length: 0\r\nConnection: Upgrade\r\nUpgrade: websocket\r\n" +
                        "Sec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==",
                    "SECOND-REQUEST-MUST-NOT-FORWARD",
                )
                assertTrue("Non-GET WebSocket attempt must be rejected: $rejected", rejected.startsWith("HTTP/1.1 400"))
                assertEquals(0, tor.records.size)
            }
        }
    }

    @Test
    fun reusedPlainHttpConnectionNeverForwardsASecondRequest() {
        FakeTorSocksServer(holdOpen = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val port = relay.start()
                assertTrue(relay.activateSiteForUri("http://example.com"))
                val credentials = requireNotNull(relay.clientCredentialsOrNull())
                val token = Base64.getEncoder().encodeToString(
                    "${credentials.username}:${credentials.password}".toByteArray(StandardCharsets.US_ASCII),
                )
                val request = ("GET http://example.com/ HTTP/1.1\r\nHost: example.com\r\n" +
                    "Proxy-Authorization: Basic $token\r\n\r\n").toByteArray(StandardCharsets.ISO_8859_1)
                Socket().use { socket ->
                    socket.connect(InetSocketAddress("127.0.0.1", port), 2_000)
                    socket.soTimeout = 3_000
                    socket.getOutputStream().write(request)
                    readHttpHeader(socket.getInputStream())
                    socket.getOutputStream().write(request)
                    val next = runCatching { socket.getInputStream().read() }
                    assertTrue(next.getOrNull() == -1 || next.exceptionOrNull() is java.net.SocketException)
                }
            }
        }
    }

    @Test
    fun malformedWebSocketHandshakesAreRejectedBeforeOpeningTor() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("http://example.com"))
                val valid = "Host: example.com\r\nConnection: Upgrade\r\nUpgrade: websocket\r\n" +
                    "Sec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ=="
                val invalid = listOf(
                    valid.replace("\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==", ""),
                    valid.replace("Sec-WebSocket-Version: 13", "Sec-WebSocket-Version: 12"),
                    valid.replace("dGhlIHNhbXBsZSBub25jZQ==", "not-base64"),
                    valid + "\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==",
                    valid.replace("Connection: Upgrade", "Connection: keep-alive"),
                    valid + "\r\nContent-Length: 1",
                    valid + "\r\nTransfer-Encoding: chunked",
                )
                invalid.forEach { headers ->
                    val rejected = proxyHttpExchange(relay, "GET http://example.com/socket HTTP/1.1", headers, "FRAME")
                    assertTrue("Malformed WebSocket handshake reached upstream: $headers / $rejected", rejected.startsWith("HTTP/1.1 400"))
                }
                assertEquals("No malformed upgrade may open a Tor stream", 0, tor.records.size)
            }
        }
    }

    @Test
    fun websocketStripsHopByHopAndConnectionNominatedHeadersButPreservesEndToEndHeaders() {
        FakeTorSocksServer(holdOpen = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("http://example.com"))
                val forwarded = proxyHttpExchange(
                    relay,
                    "GET http://example.com/chat HTTP/1.1",
                    "Host: example.com\r\nConnection: keep-alive, Upgrade, X-Remove-Me\r\n" +
                        "Upgrade: websocket\r\nSec-WebSocket-Version: 13\r\n" +
                        "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n" +
                        "X-Remove-Me: nominated\r\nKeep-Alive: timeout=5\r\n" +
                        "Proxy-Connection: keep-alive\r\nTE: trailers\r\nTrailer: X-Trailer\r\n" +
                        "X-End-To-End: preserve-me",
                    "",
                )
                assertTrue(forwarded.contains("Connection: Upgrade"))
                assertTrue(forwarded.contains("Upgrade: websocket"))
                assertTrue(forwarded.contains("Sec-WebSocket-Version: 13"))
                assertTrue(forwarded.contains("Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ=="))
                assertTrue(forwarded.contains("X-End-To-End: preserve-me"))
                listOf("X-Remove-Me:", "Keep-Alive:", "Proxy-Connection:", "TE:", "Trailer:").forEach {
                    assertFalse("Hop-by-hop/nominated header leaked: $it / $forwarded", forwarded.contains(it))
                }
                assertFalse(forwarded.contains("Proxy-Authorization:"))
                awaitRecords(tor, 1)
            }
        }
    }

    @Test
    fun websocketFramePayloadPreservesArbitraryBytesAfterHandshake() {
        FakeTorSocksServer(holdOpen = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("http://example.com"))
                val payload = String(charArrayOf(0.toChar(), 0x00ff.toChar(), 0x0080.toChar(), 'N', 'V'), 0, 5)
                val echoed = proxyHttpExchange(
                    relay,
                    "GET http://example.com/socket HTTP/1.1",
                    "Host: example.com\r\nConnection: Upgrade\r\nUpgrade: websocket\r\n" +
                        "Sec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==",
                    payload,
                )
                assertTrue("Binary frame payload was modified or truncated", echoed.endsWith(payload))
            }
        }
    }

    @Test
    fun oversizedWebSocketHandshakeHeadersAreRejectedBeforeTor() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("http://example.com"))
                val credentials = requireNotNull(relay.clientCredentialsOrNull())
                val token = Base64.getEncoder().encodeToString(
                    "${credentials.username}:${credentials.password}".toByteArray(StandardCharsets.US_ASCII),
                )
                val prefix = "GET http://example.com/socket HTTP/1.1\r\nHost: example.com\r\n" +
                    "Connection: Upgrade\r\nUpgrade: websocket\r\nSec-WebSocket-Version: 13\r\n" +
                    "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nProxy-Authorization: Basic $token\r\n"
                assertRawRequestClosed(relay.localPort, prefix + "X-Oversized: ${"a".repeat(17 * 1024)}\r\n\r\n")
                assertEquals(0, tor.records.size)
            }
        }
    }

    @Test
    fun websocketUpgradeHeadersArePreservedByTheHttpProxy() {
        FakeTorSocksServer(holdOpen = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val port = relay.start()
                assertTrue(relay.activateSiteForUri("http://example.com"))
                val credentials = requireNotNull(relay.clientCredentialsOrNull())
                Socket().use { socket ->
                    socket.connect(InetSocketAddress("127.0.0.1", port), 2_000)
                    socket.soTimeout = 3_000
                    val token = Base64.getEncoder().encodeToString(
                        "${credentials.username}:${credentials.password}".toByteArray(StandardCharsets.US_ASCII),
                    )
                    socket.getOutputStream().write(
                        ("GET http://example.com/chat HTTP/1.1\r\nHost: example.com\r\n" +
                            "Connection: Upgrade\r\nUpgrade: websocket\r\n" +
                            "Sec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n" +
                            "Proxy-Authorization: Basic $token\r\n\r\n")
                            .toByteArray(StandardCharsets.ISO_8859_1),
                    )
                    socket.getOutputStream().flush()
                    val forwarded = readHttpHeader(socket.getInputStream())
                    assertTrue(forwarded.startsWith("GET /chat HTTP/1.1\r\n"))
                    assertTrue(forwarded.contains("Connection: Upgrade"))
                    assertTrue(forwarded.contains("Upgrade: websocket"))
                    assertFalse(forwarded.contains("Proxy-Authorization"))
                }
                awaitRecords(tor, 1)
            }
        }
    }

    @Test
    fun identityRotationChangesTorCredentialsForTheSameSite() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://www.example.com"))
                openConnect(relay, "example.com:443").use { }
                awaitRecords(tor, 1)
                val before = tor.records[0]
                assertTrue(relay.rotateIdentity())
                openConnect(relay, "static.example.com:443").use { }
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
                relay.start()
                assertTrue(relay.activateSiteForUri("https://first.example.com"))
                val firstTunnel = openConnect(relay, "cdn.first-party.net:443")
                awaitRecords(tor, 1)
                assertTrue(relay.activateSiteForUri("https://second.example.org"))
                assertEquals(-1, firstTunnel.getInputStream().read())
                firstTunnel.close()
                val secondTunnel = openConnect(relay, "assets.second-party.net:443")
                awaitRecords(tor, 2)
                assertTrue(relay.rotateIdentity())
                assertEquals(-1, secondTunnel.getInputStream().read())
                secondTunnel.close()
            }
        }
    }

    @Test
    fun longLivedTunnelsDoNotStarveNewProxyHandshakes() {
        FakeTorSocksServer(holdOpen = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val port = relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                val tunnels = mutableListOf<Socket>()
                try {
                    repeat(12) { index -> tunnels += openConnect(relay, "asset$index.example.net:443") }
                    awaitRecords(tor, 12)
                    assertEquals(12, relay.activeTunnelReservationsForTests())
                    assertProxyStatus(port, requireNotNull(relay.clientCredentialsOrNull()), 503)
                    assertEquals(12, tor.records.size)
                } finally {
                    tunnels.forEach { runCatching { it.close() } }
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                    while (relay.activeTunnelReservationsForTests() != 0 && System.nanoTime() < deadline) Thread.sleep(10)
                    assertEquals(0, relay.activeTunnelReservationsForTests())
                }
            }
        }
    }

    @Test
    fun torSocksHandshakeTimeoutReturnsBadGatewayAndReleasesTunnelPermit() {
        FakeTorSocksServer(stallHandshake = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val port = relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                val credentials = requireNotNull(relay.clientCredentialsOrNull())
                val token = Base64.getEncoder().encodeToString(
                    "${credentials.username}:${credentials.password}".toByteArray(StandardCharsets.US_ASCII),
                )
                Socket().use { socket ->
                    socket.connect(InetSocketAddress("127.0.0.1", port), 2_000)
                    socket.soTimeout = 8_000
                    socket.getOutputStream().write(
                        ("CONNECT example.com:443 HTTP/1.1\r\nHost: example.com:443\r\n" +
                            "Proxy-Authorization: Basic $token\r\n\r\n")
                            .toByteArray(StandardCharsets.US_ASCII),
                    )
                    socket.getOutputStream().flush()
                    assertTrue(readHttpHeader(socket.getInputStream()).startsWith("HTTP/1.1 502"))
                }
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                while (relay.activeTunnelReservationsForTests() != 0 && System.nanoTime() < deadline) Thread.sleep(10)
                assertEquals(0, relay.activeTunnelReservationsForTests())
            }
        }
    }

    @Test
    fun oversizedDeclaredHttpBodyIsRejectedBeforeOpeningTor() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("http://example.com"))
                val rejected = proxyHttpExchange(
                    relay,
                    "POST http://example.com/upload HTTP/1.1",
                    "Host: example.com\r\nContent-Length: 33554433",
                    "",
                )
                assertTrue(rejected.startsWith("HTTP/1.1 413"))
                assertEquals(0, tor.records.size)
                assertEquals(0, relay.activeTunnelReservationsForTests())
            }
        }
    }

    @Test
    fun idleUnauthenticatedClientsAreBoundedAndExpireWithoutStarvingValidClients() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val port = relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                val blocked = (0 until 8).map {
                    Socket().apply {
                        connect(InetSocketAddress("127.0.0.1", port), 2_000)
                        soTimeout = 5_000
                    }
                }
                try {
                    assertSocketClosed(port)
                    Thread.sleep(3_500)
                    blocked.forEach { socket ->
                        val response = readHttpHeader(socket.getInputStream())
                        assertTrue("Idle unauthenticated request must time out with 408", response.startsWith("HTTP/1.1 408"))
                        assertEquals(-1, socket.getInputStream().read())
                    }
                    openConnect(relay, "after-timeout.example:443").use { }
                    val releaseDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                    while (relay.activeTunnelReservationsForTests() != 0 && System.nanoTime() < releaseDeadline) Thread.sleep(10)
                    assertEquals(0, relay.activeTunnelReservationsForTests())
                    awaitRecords(tor, 1)
                } finally {
                    blocked.forEach { runCatching { it.close() } }
                }
            }
        }
    }

    @Test
    fun torReplyWithZeroBoundAddressAndPortIsAccepted() {
        FakeTorSocksServer(zeroBoundReply = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                openConnect(relay, "zero-bound.example:443").use { }
                awaitRecords(tor, 1)
            }
        }
    }

    @Test
    fun concurrentConnectionsToOneDestinationSiteKeepOneIdentity() {
        FakeTorSocksServer(holdOpen = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://shop.example.co.uk"))
                val pool = Executors.newFixedThreadPool(8)
                try {
                    val futures = (0 until 8).map { index ->
                        pool.submit { openConnect(relay, "asset$index.cdn.example.com:443").use { } }
                    }
                    futures.forEach { it.get(20, TimeUnit.SECONDS) }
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
    fun closeSnapshotsSocketsSafelyDuringConcurrentTunnelTeardown() {
        FakeTorSocksServer(holdOpen = true).use { tor ->
            repeat(5) { iteration ->
                val relay = GuestTorIsolationRelay(tor.port) { true }
                val tunnels = mutableListOf<Socket>()
                val pool = Executors.newFixedThreadPool(8)
                try {
                    relay.start()
                    assertTrue(relay.activateSiteForUri("https://example.com"))
                    val futures = (0 until 8).map { index ->
                        pool.submit<Socket> { openConnect(relay, "asset$index.example.com:443") }
                    }
                    futures.forEach { tunnels += it.get(20, TimeUnit.SECONDS) }
                    awaitRecords(tor, (iteration + 1) * 8)

                    val start = CountDownLatch(1)
                    val closeTasks = tunnels.map { tunnel ->
                        pool.submit {
                            start.await()
                            runCatching { tunnel.close() }
                        }
                    }
                    start.countDown()
                    relay.close()
                    closeTasks.forEach { it.get(5, TimeUnit.SECONDS) }
                } finally {
                    tunnels.forEach { runCatching { it.close() } }
                    relay.close()
                    pool.shutdownNow()
                }
            }
        }
    }

    @Test
    fun controlCharactersAndOversizedHeadersAreRejectedBeforeOpeningTor() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                val credentials = requireNotNull(relay.clientCredentialsOrNull())
                val token = Base64.getEncoder().encodeToString(
                    "${credentials.username}:${credentials.password}".toByteArray(StandardCharsets.US_ASCII),
                )
                val prefix = "CONNECT example.com:443 HTTP/1.1\r\nHost: example.com:443\r\n" +
                    "Proxy-Authorization: Basic $token\r\n"
                assertRawRequestClosed(relay.localPort, prefix + "X-Invalid: value\u0001\r\n\r\n")
                assertRawRequestClosed(relay.localPort, prefix + "X-Oversized: ${"a".repeat(17 * 1024)}\r\n\r\n")
                assertEquals(0, tor.records.size)
            }
        }
    }

    @Test
    fun ambiguousHttpFramingIsRejectedBeforeOpeningTor() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val port = relay.start()
                assertTrue(relay.activateSiteForUri("http://example.com"))
                val credentials = requireNotNull(relay.clientCredentialsOrNull())
                val token = Base64.getEncoder().encodeToString(
                    "${credentials.username}:${credentials.password}".toByteArray(StandardCharsets.US_ASCII),
                )
                val requests = listOf(
                    "GET http://example.com/ HTTP/1.1\r\nHost: example.com\r\nContent-Length: 0\r\nContent-Length: 0\r\nProxy-Authorization: Basic $token\r\n\r\n",
                    "POST http://example.com/ HTTP/1.1\r\nHost: example.com\r\nTransfer-Encoding: chunked\r\nProxy-Authorization: Basic $token\r\n\r\n",
                )
                requests.forEach { request ->
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress("127.0.0.1", port), 2_000)
                        socket.soTimeout = 3_000
                        socket.getOutputStream().write(request.toByteArray(StandardCharsets.ISO_8859_1))
                        socket.getOutputStream().flush()
                        assertTrue(readHttpHeader(socket.getInputStream()).startsWith("HTTP/1.1 400"))
                    }
                }
                assertEquals(0, tor.records.size)
            }
        }
    }

    @Test
    fun foldedHeadersAndInvalidConnectAuthoritiesAreRejected() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val port = relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                val credentials = requireNotNull(relay.clientCredentialsOrNull())
                val token = Base64.getEncoder().encodeToString(
                    "${credentials.username}:${credentials.password}".toByteArray(StandardCharsets.US_ASCII),
                )
                Socket().use { socket ->
                    socket.connect(InetSocketAddress("127.0.0.1", port), 2_000)
                    socket.soTimeout = 2_000
                    socket.getOutputStream().write(
                        ("CONNECT example.com:443 HTTP/1.1\r\nHost: example.com:443\r\n X-Folded: yes\r\n" +
                            "Proxy-Authorization: Basic $token\r\n\r\n").toByteArray(StandardCharsets.US_ASCII),
                    )
                    socket.getOutputStream().flush()
                    assertTrue(readHttpHeader(socket.getInputStream()).startsWith("HTTP/1.1 400"))
                }
                assertProxyStatus(port, credentials, 400, target = "example.com:443/path")
                assertProxyStatus(port, credentials, 400, target = "bad..example:443")
                assertProxyStatus(port, credentials, 400, target = "example.com:+443")
                assertEquals(0, tor.records.size)
            }
        }
    }

    @Test
    fun adversarialHttpParserRejectsAmbiguousAndMalformedRequestsBeforeTor() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val port = relay.start()
                assertTrue(relay.activateSiteForUri("http://example.com"))
                val credentials = requireNotNull(relay.clientCredentialsOrNull())
                val token = Base64.getEncoder().encodeToString(
                    "${credentials.username}:${credentials.password}".toByteArray(StandardCharsets.US_ASCII),
                )
                val validPrefix = "CONNECT example.com:443 HTTP/1.1\r\nHost: example.com:443\r\n" +
                    "Proxy-Authorization: Basic $token\r\n"
                val attacks = listOf(
                    "CONNECT  example.com:443 HTTP/1.1\r\nHost: example.com:443\r\nProxy-Authorization: Basic $token\r\n\r\n",
                    "CONNECT example.com:443  HTTP/1.1\r\nHost: example.com:443\r\nProxy-Authorization: Basic $token\r\n\r\n",
                    validPrefix + "Host: example.com:443\r\n\r\n",
                    validPrefix + "Host : example.com:443\r\n\r\n",
                    validPrefix + "Content-Length: 1\r\nContent-Length: 2\r\n\r\n",
                    validPrefix + "Transfer-Encoding: chunked\r\nContent-Length: 0\r\n\r\n",
                    validPrefix + "Transfer-Encoding: chunked\r\nTransfer-Encoding: identity\r\n\r\n",
                    "POST http://example.com/ HTTP/1.1\r\nHost: example.com\r\n" +
                        "Proxy-Authorization: Basic $token\r\nContent-Length: 1\r\nContent-Length: 2\r\n\r\n",
                    validPrefix + "Transfer-Encoding: chunked, identity\r\n\r\n",
                    validPrefix + "X-Invalid: value\u0000byte\r\n\r\n",
                    validPrefix + "X-Invalid: value\u007fbyte\r\n\r\n",
                    "CONNECT caf\u00e9.example:443 HTTP/1.1\r\nHost: caf\u00e9.example:443\r\n" +
                        "Proxy-Authorization: Basic $token\r\n\r\n",
                    validPrefix + " X-Folded: value\r\n\r\n",
                    "CONNECT example.com:443 HTTP/1.1\nHost: example.com:443\nProxy-Authorization: Basic $token\n\n",
                    "CONNECT example.com:443 HTTP/1.1\rHost: example.com:443\r\nProxy-Authorization: Basic $token\r\n\r\n",
                    "CONNECT example.com:443 HTTP/1.1\r\r\nHost: example.com:443\r\nProxy-Authorization: Basic $token\r\n\r\n",
                    "GET / HTTP/1.1\r\nHost: example.com\r\nProxy-Authorization: Basic $token\r\n\r\n",
                    "GET http://exa%GGmple.com/ HTTP/1.1\r\nHost: example.com\r\n" +
                        "Proxy-Authorization: Basic $token\r\n\r\n",
                )
                attacks.forEach { assertRawRequestClosed(port, it) }

                Socket().use { socket ->
                    socket.connect(InetSocketAddress("127.0.0.1", port), 2_000)
                    socket.soTimeout = 3_000
                    socket.getOutputStream().write(
                        ("CONNECT example.com:443 HTTP/1.1\r\nHost: example.com:443\r\n" +
                            "Proxy-Authorization: Basic $token\r\nX-Incomplete: ").toByteArray(StandardCharsets.US_ASCII),
                    )
                    socket.getOutputStream().flush()
                    socket.shutdownOutput()
                    assertTrue(readHttpHeader(socket.getInputStream()).startsWith("HTTP/1.1 400"))
                }
                assertEquals("No malformed request may reach the Tor SOCKS endpoint", 0, tor.records.size)
                assertEquals("Rejected requests must not reserve tunnel capacity", 0, relay.activeTunnelReservationsForTests())
                assertEquals("Rejected requests must not leak release callbacks", 0, relay.activeTunnelReleaseCallbacksForTests())
                val releaseDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                while ((relay.activeHandshakeReservationsForTests() != 0 ||
                        relay.activeUnauthenticatedReservationsForTests() != 0) &&
                    System.nanoTime() < releaseDeadline
                ) Thread.sleep(10)
                assertEquals(0, relay.activeHandshakeReservationsForTests())
                assertEquals(0, relay.activeUnauthenticatedReservationsForTests())
                openConnect(relay, "healthy-after-malformed.example:443").use { }
                awaitRecords(tor, 1)
                assertEquals("A fresh valid request after malformed peers must parse normally",
                    "healthy-after-malformed.example", tor.records.single().destinationHost)
            }
        }
    }

    @Test
    fun unsupportedProxyTargetIsRejectedWithoutOpeningTor() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                val port = relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                val credentials = requireNotNull(relay.clientCredentialsOrNull())
                assertProxyStatus(port, credentials, 400, method = "CONNECT", target = "example.com")
                assertEquals(0, tor.records.size)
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
            try { relay.start() } catch (_: IllegalStateException) { rejected = true }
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
    fun relayAdmitsTheInitialPendingNavigationButRejectsWhenTorIsNotReady() {
        FakeTorSocksServer().use { tor ->
            var ready = true
            GuestTorIsolationRelay(tor.port) { ready }.use { relay ->
                val port = relay.start()
                assertSocketClosed(port)
                val pending = relay.beginSiteNavigation("https://example.com")
                assertTrue(pending.allowed)
                openConnect(relay, "example.com:443").use { }
                awaitRecords(tor, 1)
                assertTrue(relay.commitSiteNavigation(pending.token))
                ready = false
                assertSocketClosed(port)
            }
        }
    }

    @Test
    fun plainHttpBodyForwardsExactlyContentLengthWhenClientCoalescesExtraBytes() {
        FakeTorSocksServer(holdOpen = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("http://example.com"))
                val echoed = proxyHttpExchange(
                    relay,
                    "POST http://example.com/upload HTTP/1.1",
                    "Host: example.com\r\nContent-Length: 4",
                    "DATAEXTRA",
                )
                assertTrue("Declared body bytes were not forwarded: $echoed", echoed.endsWith("DATA"))
                assertFalse("Bytes beyond Content-Length leaked upstream: $echoed", echoed.contains("EXTRA"))
            }
        }
    }

    @Test
    fun unsupportedUpgradeDoesNotDisableThePlainHttpByteLimit() {
        FakeTorSocksServer(holdOpen = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("http://example.com"))
                val rejected = proxyHttpExchange(
                    relay,
                    "GET http://example.com/ HTTP/1.1",
                    "Host: example.com\r\nConnection: Upgrade\r\nUpgrade: h2c",
                    "SECOND-REQUEST-MUST-NOT-FORWARD",
                )
                assertTrue("Unsupported protocol upgrade must be rejected: $rejected", rejected.startsWith("HTTP/1.1 400"))
                assertEquals(0, tor.records.size)
            }
        }
    }

    @Test
    fun websocketUpgradeKeepsItsPostHeaderStreamUnbounded() {
        FakeTorSocksServer(holdOpen = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("http://example.com"))
                val echoed = proxyHttpExchange(
                    relay,
                    "GET http://example.com/socket HTTP/1.1",
                    "Host: example.com\r\nConnection: keep-alive, Upgrade\r\nUpgrade: websocket\r\n" +
                        "Sec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==",
                    "FRAME-DATA",
                )
                assertTrue(echoed.contains("Upgrade: websocket"))
                assertTrue("WebSocket frame bytes were truncated: $echoed", echoed.endsWith("FRAME-DATA"))
            }
        }
    }

    private fun awaitTunnelCleanup(relay: GuestTorIsolationRelay) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
        while ((relay.activeTunnelReservationsForTests() != 0 || relay.activeTunnelReleaseCallbacksForTests() != 0) &&
            System.nanoTime() < deadline
        ) {
            Thread.sleep(10)
        }
        assertEquals(0, relay.activeTunnelReservationsForTests())
        assertEquals(0, relay.activeTunnelReleaseCallbacksForTests())
    }

    private fun openConnect(relay: GuestTorIsolationRelay, authority: String): Socket {
        val credentials = requireNotNull(relay.clientCredentialsOrNull())
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress("127.0.0.1", relay.localPort), 2_000)
            socket.soTimeout = 10_000
            val token = Base64.getEncoder().encodeToString(
                "${credentials.username}:${credentials.password}".toByteArray(StandardCharsets.US_ASCII),
            )
            socket.getOutputStream().write(
                ("CONNECT $authority HTTP/1.1\r\nHost: $authority\r\nProxy-Authorization: Basic $token\r\n\r\n")
                    .toByteArray(StandardCharsets.US_ASCII),
            )
            socket.getOutputStream().flush()
            val response = try {
                readHttpHeader(socket.getInputStream())
            } catch (error: EOFException) {
                // Intermittent in CI: record which tunnel was dropped and what the relay still held.
                throw AssertionError(
                    "Relay closed CONNECT $authority without a response: " +
                        "running=${relay.isRunningForTests()}, site=${relay.activeSiteForTests()}, " +
                        "tunnels=${relay.activeTunnelReservationsForTests()}, " +
                        "handshakes=${relay.activeHandshakeReservationsForTests()}",
                    error,
                )
            }
            assertTrue("Expected 200 CONNECT response but got $response", response.startsWith("HTTP/1.1 200"))
            return socket
        } catch (error: Throwable) {
            runCatching { socket.close() }
            throw error
        }
    }

    @Test
    fun failedSiteNavigationDoesNotReassignTheOldDestinationIdentity() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://first.example.com"))
                openConnect(relay, "first.example.com:443").use { }
                awaitRecords(tor, 1)
                val previousIdentity = tor.records[0].username

                val pending = relay.beginSiteNavigation("https://second.example.net")
                assertTrue(pending.allowed)
                val token = requireNotNull(pending.token)

                // Requests still owned by the old document keep the old destination identity.
                openConnect(relay, "assets.first.example.com:443").use { }
                awaitRecords(tor, 2)
                assertEquals(previousIdentity, tor.records[1].username)

                // The pending destination gets its own identity before the navigation commits.
                openConnect(relay, "second.example.net:443").use { }
                awaitRecords(tor, 3)
                assertNotEquals(previousIdentity, tor.records[2].username)

                assertTrue(relay.cancelSiteNavigation(token))
                openConnect(relay, "assets.first.example.com:443").use { }
                awaitRecords(tor, 4)
                assertEquals(previousIdentity, tor.records[3].username)
            }
        }
    }

    @Test
    fun committedSiteNavigationKeepsTheDestinationIdentity() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://first.example.com"))
                val pending = relay.beginSiteNavigation("https://second.example.net")
                assertTrue(pending.allowed)
                val token = requireNotNull(pending.token)
                openConnect(relay, "second.example.net:443").use { }
                awaitRecords(tor, 1)
                val destinationIdentity = tor.records[0].username
                assertTrue(relay.commitSiteNavigation(token))
                openConnect(relay, "assets.second.example.net:443").use { }
                awaitRecords(tor, 2)
                assertEquals(destinationIdentity, tor.records[1].username)
            }
        }
    }

    @Test
    fun cancellingPendingNavigationClosesItsInFlightDestinationTunnel() {
        FakeTorSocksServer(holdOpen = true).use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://first.example.com"))
                val pending = relay.beginSiteNavigation("https://second.example.net")
                assertTrue(pending.allowed)
                val tunnel = openConnect(relay, "second.example.net:443")
                try {
                    awaitRecords(tor, 1)
                    assertTrue(relay.cancelSiteNavigation(pending.token))
                    tunnel.soTimeout = 2_000
                    val closedByRelay = try {
                        tunnel.getInputStream().read() == -1
                    } catch (_: java.net.SocketException) {
                        true
                    }
                    assertTrue("Cancelled navigation tunnel must be closed", closedByRelay)
                } finally {
                    tunnel.close()
                }
            }
        }
    }

    @Test
    fun staleNavigationCancellationCannotUndoANewerRedirect() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://first.example.com"))
                val first = relay.beginSiteNavigation("https://redirect-one.com")
                val redirect = relay.beginSiteNavigation("https://redirect-two.com", isRedirect = true)
                assertTrue(first.allowed)
                assertTrue(redirect.allowed)
                assertFalse(relay.cancelSiteNavigation(first.token))
                assertEquals("example.com", relay.activeSiteForTests())
                assertTrue(relay.commitSiteNavigation(redirect.token))
                assertEquals("redirect-two.com", relay.activeSiteForTests())
            }
        }
    }

    @Test
    fun independentNavigationToSameSiteSupersedesPendingNavigationToken() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://first.example.com"))
                val first = relay.beginSiteNavigation("https://next.example.net/one")
                val second = relay.beginSiteNavigation("https://next.example.net/two")
                assertTrue(first.allowed)
                assertTrue(second.allowed)
                assertNotEquals(first.token, second.token)
                assertFalse(relay.commitSiteNavigation(first.token))
                assertTrue(relay.commitSiteNavigation(second.token))
            }
        }
    }

    @Test
    fun readinessWatchdogInvalidatesRelayAndClosesItsListenerWhenTorStops() {
        FakeTorSocksServer().use { tor ->
            val ready = AtomicBoolean(true)
            GuestTorIsolationRelay(tor.port) { ready.get() }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://watchdog.example"))
                assertTrue(relay.isRunningForTests())
                ready.set(false)
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                while (relay.isRunningForTests() && System.nanoTime() < deadline) Thread.sleep(20)
                assertFalse("Tor loss must invalidate the relay within the watchdog bound", relay.isRunningForTests())
                assertEquals(0, relay.localPort)
                assertEquals(null, relay.clientCredentialsOrNull())
            }
        }
    }

    @Test
    fun aboutBlankDuringPendingNavigationKeepsThePendingIdentityTransaction() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://first.example.com"))
                val navigation = GuestTorSiteNavigationLifecycle(
                    begin = relay::beginSiteNavigation,
                    commit = relay::commitSiteNavigation,
                    cancel = relay::cancelSiteNavigation,
                )
                assertTrue(navigation.onLoadRequest("https://second.example.net", isRedirect = false))
                assertEquals("example.com", relay.activeSiteForTests())
                // The production relay returns the same pending token for about:blank.
                // The lifecycle must not cancel that token while replacing its URI.
                assertTrue(navigation.onLoadRequest("about:blank", isRedirect = false))
                assertEquals(1, navigation.pendingCountForTests())
                navigation.onPageStart("about:blank")
                assertTrue(navigation.onPageStop(success = true))
                assertEquals("example.net", relay.activeSiteForTests())
            }
        }
    }

    @Test
    fun activeTunnelsCloseWhenTorReadinessIsLost() {
        FakeTorSocksServer(holdOpen = true).use { tor ->
            var ready = true
            GuestTorIsolationRelay(tor.port) { ready }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                openConnect(relay, "example.com:443").use { tunnel ->
                    awaitRecords(tor, 1)
                    ready = false
                    tunnel.soTimeout = 2_500
                    assertEquals(-1, tunnel.getInputStream().read())
                }
            }
        }
    }

    @Test
    fun pendingCrossSiteNavigationKeepsOldAndNewDestinationIdentitiesSeparate() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://first.example.com"))
                openConnect(relay, "first.example.com:443").use { }
                awaitRecords(tor, 1)
                val firstIdentity = tor.records[0].username

                val pending = relay.beginSiteNavigation("https://second.example.net")
                assertTrue(pending.allowed)
                assertEquals("example.com", relay.activeSiteForTests())

                openConnect(relay, "assets.first.example.com:443").use { }
                awaitRecords(tor, 2)
                assertEquals(firstIdentity, tor.records[1].username)

                openConnect(relay, "second.example.net:443").use { }
                awaitRecords(tor, 3)
                val secondIdentity = tor.records[2].username
                assertNotEquals(firstIdentity, secondIdentity)

                assertTrue(relay.commitSiteNavigation(pending.token))
                openConnect(relay, "assets.second.example.net:443").use { }
                awaitRecords(tor, 4)
                assertEquals(secondIdentity, tor.records[3].username)
            }
        }
    }

    @Test
    fun unauthenticatedLoopbackClientsCannotConsumeAuthenticatedTunnelCapacity() {
        FakeTorSocksServer().use { tor ->
            GuestTorIsolationRelay(tor.port) { true }.use { relay ->
                relay.start()
                assertTrue(relay.activateSiteForUri("https://example.com"))
                val idleClients = (1..relay.unauthenticatedAdmissionLimitForTests()).map {
                    Socket().apply { connect(InetSocketAddress("127.0.0.1", relay.localPort), 1_000) }
                }
                try {
                    Thread.sleep(100)
                    idleClients.forEach { idle ->
                        idle.soTimeout = 100
                        assertThrows(SocketTimeoutException::class.java) {
                            idle.getInputStream().read()
                        }
                    }
                    Socket().use { rejected ->
                        rejected.connect(InetSocketAddress("127.0.0.1", relay.localPort), 1_000)
                        rejected.soTimeout = 1_000
                        assertEquals(-1, rejected.getInputStream().read())
                    }
                } finally {
                    idleClients.forEach { runCatching { it.close() } }
                }
                openConnect(relay, "example.com:443").use { }
                awaitRecords(tor, 1)
            }
        }
    }

    private fun proxyHttpExchange(
        relay: GuestTorIsolationRelay,
        requestLine: String,
        headers: String,
        payload: String,
    ): String {
        val credentials = requireNotNull(relay.clientCredentialsOrNull())
        val token = Base64.getEncoder().encodeToString(
            "${credentials.username}:${credentials.password}".toByteArray(StandardCharsets.US_ASCII),
        )
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", relay.localPort), 2_000)
            socket.soTimeout = 5_000
            socket.getOutputStream().write(
                ("$requestLine\r\n$headers\r\nProxy-Authorization: Basic $token\r\n\r\n$payload")
                    .toByteArray(StandardCharsets.ISO_8859_1),
            )
            socket.getOutputStream().flush()
            socket.shutdownOutput()
            val echoed = ByteArrayOutputStream()
            val buffer = ByteArray(1024)
            while (true) {
                val count = socket.getInputStream().read(buffer)
                if (count < 0) break
                echoed.write(buffer, 0, count)
            }
            return String(echoed.toByteArray(), StandardCharsets.ISO_8859_1)
        }
    }

    private fun assertRawRequestClosed(port: Int, request: String) {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), 2_000)
            socket.soTimeout = 3_000
            socket.getOutputStream().write(request.toByteArray(StandardCharsets.ISO_8859_1))
            socket.getOutputStream().flush()
            val input = socket.getInputStream()
            val first = try { input.read() } catch (_: java.net.SocketException) { -1 }
            if (first >= 0) {
                val response = (first.toChar().toString() + readHttpHeader(input))
                assertTrue("Malformed request must receive a deterministic client error: $response",
                    response.startsWith("HTTP/1.1 400") || response.startsWith("HTTP/1.1 408"))
                assertEquals("Rejected parser request must close the connection", -1, input.read())
            }
        }
    }

    private fun assertProxyRejected(port: Int, credentials: GuestTorProxyCredentials?) {
        val socket = Socket()
        socket.use {
            socket.connect(InetSocketAddress("127.0.0.1", port), 2_000)
            socket.soTimeout = 2_000
            val authorization = credentials?.let {
                val token = Base64.getEncoder().encodeToString(
                    "${it.username}:${it.password}".toByteArray(StandardCharsets.US_ASCII),
                )
                "Proxy-Authorization: Basic $token\r\n"
            }.orEmpty()
            socket.getOutputStream().write(
                ("CONNECT example.com:443 HTTP/1.1\r\nHost: example.com:443\r\n$authorization\r\n")
                    .toByteArray(StandardCharsets.US_ASCII),
            )
            socket.getOutputStream().flush()
            assertTrue(readHttpHeader(socket.getInputStream()).startsWith("HTTP/1.1 407"))
        }
    }

    private fun assertProxyStatus(
        port: Int,
        credentials: GuestTorProxyCredentials,
        status: Int,
        method: String = "CONNECT",
        target: String = "overflow.example:443",
    ) {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), 2_000)
            socket.soTimeout = 3_000
            val token = Base64.getEncoder().encodeToString(
                "${credentials.username}:${credentials.password}".toByteArray(StandardCharsets.US_ASCII),
            )
            socket.getOutputStream().write(
                ("$method $target HTTP/1.1\r\nHost: $target\r\nProxy-Authorization: Basic $token\r\n\r\n")
                    .toByteArray(StandardCharsets.US_ASCII),
            )
            socket.getOutputStream().flush()
            assertTrue(readHttpHeader(socket.getInputStream()).startsWith("HTTP/1.1 $status"))
        }
    }

    private fun assertSocketClosed(port: Int) {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), 1_000)
            socket.soTimeout = 1_000
            val closedByPeer = try {
                socket.getInputStream().read() == -1
            } catch (_: java.net.SocketException) {
                true
            }
            assertTrue("Relay must close the rejected local connection", closedByPeer)
        }
    }

    private fun readHttpHeader(input: java.io.InputStream): String {
        val bytes = ByteArrayOutputStream()
        var state = 0
        while (bytes.size() < 16 * 1024) {
            val next = input.read()
            if (next < 0) throw EOFException("HTTP peer closed before response headers.")
            bytes.write(next)
            state = when (state) {
                0 -> if (next == 13) 1 else 0
                1 -> if (next == 10) 2 else if (next == 13) 1 else 0
                2 -> if (next == 13) 3 else 0
                else -> if (next == 10) 4 else if (next == 13) 1 else 0
            }
            if (state == 4) return String(bytes.toByteArray(), StandardCharsets.ISO_8859_1)
        }
        throw IllegalStateException("HTTP response headers exceed test limit.")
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
        private val methodVersion: Int = 0x05,
        private val selectedMethod: Int = 0x02,
        private val authStatus: Int = 0x00,
        private val replyCode: Int = 0x00,
        private val replyAddressType: Int = 0x01,
        private val stallHandshake: Boolean = false,
        private val resetAfterHandshake: Boolean = false,
        private val stallTunnelRead: Boolean = false,
    ) : Closeable {
        data class Record(
            val username: String,
            val password: String,
            val destinationHost: String,
            val destinationCommand: Int,
            val destinationAddressType: Int,
        )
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
        }.apply { isDaemon = true; start() }
        val port: Int get() = server.localPort

        private fun handle(socket: Socket) {
            socket.use {
                try {
                    socket.soTimeout = 10_000
                    val input = socket.getInputStream()
                    val output = socket.getOutputStream()
                    assertEquals(0x05, input.read())
                    assertEquals(0x01, input.read())
                    assertEquals(0x02, input.read())
                    output.write(byteArrayOf(methodVersion.toByte(), selectedMethod.toByte()))
                    output.flush()
                    if (methodVersion != 0x05 || selectedMethod != 0x02) return
                    if (stallHandshake) { Thread.sleep(7_000); return }
                    assertEquals(0x01, input.read())
                    val username = readExact(input, input.read()).toString(StandardCharsets.UTF_8)
                    val password = readExact(input, input.read()).toString(StandardCharsets.UTF_8)
                    output.write(byteArrayOf(0x01, authStatus.toByte()))
                    output.flush()
                    if (authStatus != 0x00) return
                    val header = readExact(input, 4)
                    assertEquals(0x05, header[0].toInt() and 0xff)
                    assertEquals(0x01, header[1].toInt() and 0xff)
                    val addressType = header[3].toInt() and 0xff
                    val host = when (addressType) {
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
                    records.add(Record(username, password, host, header[1].toInt() and 0xff, addressType))
                    val replyAddress = when (replyAddressType) {
                        0x01 -> byteArrayOf(127, 0, 0, 1)
                        0x03 -> "tor-bound.test".toByteArray(StandardCharsets.US_ASCII).let { byteArrayOf(it.size.toByte()) + it }
                        0x04 -> ByteArray(16)
                        else -> byteArrayOf()
                    }
                    val replyPort = if (zeroBoundReply) byteArrayOf(0, 0) else byteArrayOf(0x01, 0xbb.toByte())
                    output.write(byteArrayOf(0x05, replyCode.toByte(), 0x00, replyAddressType.toByte()) + replyAddress + replyPort)
                    output.flush()
                    if (resetAfterHandshake) {
                        Thread.sleep(100)
                        socket.setSoLinger(true, 0)
                        return
                    }
                    if (stallTunnelRead) {
                        Thread.sleep(10_000)
                        return
                    }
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
