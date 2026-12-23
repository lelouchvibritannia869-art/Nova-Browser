package com.nova.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicReference

class TorProxyAvailabilityTest {
    @Test
    fun guestReadinessRequiresExplicitTorExitConfirmation() {
        assertTrue(TorProxyAvailability.isTorCheckResponse("""{"IsTor":true,"IP":"198.51.100.20"}"""))
        assertFalse(TorProxyAvailability.isTorCheckResponse("""{"IsTor":false}"""))
        assertFalse(TorProxyAvailability.isTorCheckResponse("""{"IP":"198.51.100.20"}"""))
        assertFalse(TorProxyAvailability.isTorCheckResponse("not-json"))
    }

    @Test
    fun socksAuthCapabilityProbeRequiresAndCompletesUsernamePasswordHandshake() {
        ServerSocket(0).use { server ->
            val failure = AtomicReference<Throwable?>()
            val peer = Thread {
                try {
                    server.accept().use { socket ->
                        socket.soTimeout = 2_000
                        val input = socket.getInputStream()
                        val output = socket.getOutputStream()
                        check(input.read() == 0x05)
                        check(input.read() == 0x01)
                        check(input.read() == 0x02)
                        output.write(byteArrayOf(0x05, 0x02))
                        output.flush()
                        check(input.read() == 0x01)
                        val userLength = input.read()
                        check(userLength in 1..255)
                        repeat(userLength) { check(input.read() >= 0) }
                        val passLength = input.read()
                        check(passLength in 1..255)
                        repeat(passLength) { check(input.read() >= 0) }
                        output.write(byteArrayOf(0x01, 0x00))
                        output.flush()
                    }
                } catch (error: Throwable) {
                    failure.set(error)
                }
            }.apply {
                isDaemon = true
                start()
            }
            assertTrue(TorProxyAvailability.supportsSocksUsernamePassword(server.localPort, 2_000))
            peer.join(2_000)
            failure.get()?.let { throw AssertionError("SOCKS auth fixture failed", it) }
        }
    }

    @Test
    fun socksAuthCapabilityRejectsInvalidPort() {
        assertFalse(TorProxyAvailability.supportsSocksUsernamePassword(0))
        assertFalse(TorProxyAvailability.supportsSocksUsernamePassword(65_536))
    }

    @Test
    fun socksAuthCapabilityRejectsNoAuthOnlyEndpoint() {
        ServerSocket(0).use { server ->
            val peer = Thread {
                runCatching {
                    server.accept().use { socket ->
                        socket.soTimeout = 2_000
                        val input = socket.getInputStream()
                        val output = socket.getOutputStream()
                        input.read()
                        input.read()
                        input.read()
                        output.write(byteArrayOf(0x05, 0x00))
                        output.flush()
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }
            assertFalse(TorProxyAvailability.supportsSocksUsernamePassword(server.localPort, 2_000))
            peer.join(2_000)
        }
    }
}
