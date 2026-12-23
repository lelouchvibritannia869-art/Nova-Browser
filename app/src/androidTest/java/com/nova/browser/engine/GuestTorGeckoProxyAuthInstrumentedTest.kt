package com.nova.browser.engine

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class GuestTorGeckoProxyAuthInstrumentedTest {
    @Test
    fun geckoViewAnswersHttpProxyChallengeWithSessionCredentials() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 20_000 }
        val authenticated = CountDownLatch(1)
        val promptSeen = AtomicBoolean(false)
        val serverFailure = AtomicReference<Throwable?>()
        val expectedUser = "nova-guest-instrumented-user"
        val expectedPassword = "nova-guest-instrumented-password"

        val serverThread = Thread({
            try {
                server.accept().use { first ->
                    first.soTimeout = 5_000
                    val request = readHeader(first)
                    assertTrue("Expected HTTPS to use HTTP CONNECT", request.startsWith("CONNECT example.invalid:443 HTTP/1.1"))
                    assertFalse("Gecko should challenge before sending credentials", request.contains("Proxy-Authorization:", ignoreCase = true))
                    first.getOutputStream().write(
                        ("HTTP/1.1 407 Proxy Authentication Required\r\n" +
                            "Proxy-Authenticate: Basic realm=\"Nova Guest Tor Test\"\r\n" +
                            "Connection: close\r\nContent-Length: 0\r\n\r\n")
                            .toByteArray(StandardCharsets.US_ASCII),
                    )
                    first.getOutputStream().flush()
                }
                server.accept().use { authenticatedSocket ->
                    authenticatedSocket.soTimeout = 5_000
                    val request = readHeader(authenticatedSocket)
                    val authorization = request.lineSequence().firstOrNull {
                        it.startsWith("Proxy-Authorization: Basic ", ignoreCase = true)
                    }
                    assertTrue("Gecko did not resend proxy credentials", authorization != null)
                    val expectedToken = Base64.getEncoder().encodeToString(
                        "$expectedUser:$expectedPassword".toByteArray(StandardCharsets.US_ASCII),
                    )
                    assertTrue("Gecko sent unexpected proxy credentials", requireNotNull(authorization).endsWith(expectedToken))
                    authenticatedSocket.getOutputStream().write(
                        "HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\nContent-Length: 0\r\n\r\n"
                            .toByteArray(StandardCharsets.US_ASCII),
                    )
                    authenticatedSocket.getOutputStream().flush()
                    authenticated.countDown()
                }
            } catch (error: Throwable) {
                serverFailure.set(error)
                authenticated.countDown()
            }
        }, "Nova-Gecko-Proxy-Auth-Test").apply { isDaemon = true; start() }

        val configFile = File(context.cacheDir, "nova-gecko-proxy-auth-test.yaml")
        var runtime: GeckoRuntime? = null
        var session: GeckoSession? = null
        try {
            configFile.writeText(GeckoTorRuntimeConfig.yaml(server.localPort))
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                runtime = GeckoRuntime.create(
                    context,
                    GeckoRuntimeSettings.Builder().configFilePath(configFile.absolutePath).build(),
                )
                val next = GeckoSession()
                session = next
                next.promptDelegate = object : GeckoSession.PromptDelegate {
                    override fun onAuthPrompt(
                        session: GeckoSession,
                        prompt: GeckoSession.PromptDelegate.AuthPrompt,
                    ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
                        val proxyFlag = GeckoSession.PromptDelegate.AuthPrompt.AuthOptions.Flags.PROXY
                        if ((prompt.authOptions.flags and proxyFlag) == 0) return null
                        promptSeen.set(true)
                        return GeckoResult.fromValue(prompt.confirm(expectedUser, expectedPassword))
                    }
                }
                next.open(requireNotNull(runtime))
                next.loadUri("https://example.invalid/")
            }
            assertTrue("GeckoView did not retry after the proxy challenge", authenticated.await(20, TimeUnit.SECONDS))
            assertNull("Proxy test server failed", serverFailure.get())
            assertTrue("GeckoView did not invoke the proxy-auth prompt delegate", promptSeen.get())
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                runCatching { session?.close() }
                runCatching { runtime?.shutdown() }
            }
            runCatching { server.close() }
            runCatching { serverThread.join(1_000) }
            runCatching { configFile.delete() }
        }
    }

    private fun readHeader(socket: Socket): String {
        val input = socket.getInputStream()
        val bytes = ByteArrayOutputStream()
        var state = 0
        while (bytes.size() < 16 * 1024) {
            val next = input.read()
            if (next < 0) throw IllegalStateException("Proxy client closed before sending headers.")
            bytes.write(next)
            state = when (state) {
                0 -> if (next == 13) 1 else 0
                1 -> if (next == 10) 2 else if (next == 13) 1 else 0
                2 -> if (next == 13) 3 else 0
                else -> if (next == 10) 4 else if (next == 13) 1 else 0
            }
            if (state == 4) return String(bytes.toByteArray(), StandardCharsets.ISO_8859_1)
        }
        throw IllegalStateException("Proxy request headers exceeded the test limit.")
    }

    private fun String.contains(value: String, ignoreCase: Boolean): Boolean =
        this.indexOf(value, ignoreCase = ignoreCase) >= 0
}
