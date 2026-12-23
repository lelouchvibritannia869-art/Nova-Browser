package com.nova.browser.engine

import com.google.common.net.InternetDomainName
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.net.InetAddress
import java.net.IDN
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Per-first-party-site SOCKS isolation for the single Guest GeckoSession owned by
 * IsolatedGeckoActivity. Gecko connects to this loopback SOCKS5 endpoint without
 * auth; the relay authenticates to Tor with (eTLD+1, identity nonce). All TCP
 * connections made while a top-level site is active inherit that site's Tor
 * isolation identity, including third-party resources.
 *
 * A top-level site change increments the connection generation and closes every
 * old stream before new requests can be forwarded. No DNS lookup is performed
 * by this relay: SOCKS domain address bytes are forwarded unchanged to Tor.
 */
@Suppress("TooManyFunctions", "MagicNumber")
internal class GuestTorIsolationRelay(
    private val torPort: Int,
    private val isTorReady: () -> Boolean,
) : Closeable {
    private data class SiteContext(val site: String, val nonce: String, val generation: Long)
    private data class SocksMessage(val commandOrReply: Int, val raw: ByteArray)

    private val lock = Any()
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val threadIds = AtomicInteger()
    private val tunnelSlots = java.util.concurrent.Semaphore(24)

    // Handshakes never share a pool with long-lived socket pumps. A busy set of
    // tunnels therefore cannot starve the accept/handshake path.
    private val handshakeWorkers = ThreadPoolExecutor(
        HANDSHAKE_CORE_THREADS,
        MAX_HANDSHAKE_THREADS,
        30L,
        TimeUnit.SECONDS,
        ArrayBlockingQueue(MAX_QUEUED_HANDSHAKES),
        ThreadFactory { task ->
            Thread(task, "Nova-Guest-Tor-Handshake-${threadIds.incrementAndGet()}").apply { isDaemon = true }
        },
        ThreadPoolExecutor.AbortPolicy(),
    )

    // Only long-lived socket pumps run here. The bounded queue absorbs bursts;
    // if it fills, that tunnel fails closed while handshakeWorkers keep accepting.
    private val tunnelWorkers = ThreadPoolExecutor(
        MAX_TUNNEL_WORKER_THREADS,
        MAX_TUNNEL_WORKER_THREADS,
        30L,
        TimeUnit.SECONDS,
        ArrayBlockingQueue(MAX_QUEUED_TUNNEL_PUMPS),
        ThreadFactory { task ->
            Thread(task, "Nova-Guest-Tor-Tunnel-${threadIds.incrementAndGet()}").apply { isDaemon = true }
        },
        ThreadPoolExecutor.AbortPolicy(),
    ).apply {
        allowCoreThreadTimeOut(true)
    }
    private var listener: ServerSocket? = null
    private var activeSite: String? = null
    private var closed = false
    private var identityNonce: String = randomToken()
    private var generation = 0L

    @Volatile
    private var running = false

    @Volatile
    var localPort: Int = 0
        private set

    fun start(): Int = synchronized(lock) {
        check(!closed) { "Guest Tor isolation relay is closed." }
        check(!running) { "Guest Tor isolation relay is already running." }
        require(torPort in MIN_PORT..MAX_PORT) { "Tor SOCKS port is invalid." }
        check(safeTorReady()) { "Tor is not verified and ready." }
        val server = ServerSocket()
        server.reuseAddress = false
        server.bind(InetSocketAddress(LOOPBACK, 0), ACCEPT_BACKLOG)
        listener = server
        localPort = server.localPort
        running = true
        Thread({ acceptLoop(server) }, "Nova-Guest-Tor-Relay-Accept").apply {
            isDaemon = true
            start()
        }
        localPort
    }

    /**
     * Called synchronously from Gecko's top-level onLoadRequest callback. A site
     * change invalidates and closes old sockets before Gecko is allowed to load
     * the new document. Non-network internal pages clear the active site.
     */
    @Suppress("ReturnCount")
    fun activateSiteForUri(uri: String): Boolean {
        val scheme = uri.substringBefore(':', "").lowercase(Locale.ROOT)
        val aboutPage = uri.substringAfter(':', "").substringBefore('#').substringBefore('?')
        if (scheme == "about" && aboutPage.equals("blank", ignoreCase = true)) {
            // about:blank inherits the creator's origin; retain the current site key.
            return isRunningAndReady()
        }
        if (scheme != "http" && scheme != "https" && scheme != "blob") {
            clearActiveSite()
            return isRunningAndReady()
        }
        val site = GuestTorSiteKey.fromUri(uri) ?: return false
        return activateSite(site)
    }

    @Suppress("ReturnCount")
    internal fun activateSite(site: String): Boolean {
        val normalized = site.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty() || normalized.toByteArray(StandardCharsets.UTF_8).size > MAX_SOCKS_CREDENTIAL_BYTES) {
            return false
        }
        val staleSockets = synchronized(lock) {
            if (!running) {
                return false
            }
            if (activeSite == normalized) {
                return isRunningAndReady()
            }
            activeSite = normalized
            generation += 1L
            tunnelWorkers.queue.clear()
            sockets.toList()
        }
        staleSockets.forEach(::closeTracked)
        return isRunningAndReady()
    }

    /** Rotates all site credentials atomically and terminates streams on old circuits. */
    fun rotateIdentity(): Boolean {
        val staleSockets = synchronized(lock) {
            if (!running) return false
            identityNonce = randomToken()
            generation += 1L
            tunnelWorkers.queue.clear()
            sockets.toList()
        }
        staleSockets.forEach(::closeTracked)
        return true
    }

    internal fun activeSiteForTests(): String? = synchronized(lock) { activeSite }

    private fun clearActiveSite() {
        val staleSockets = synchronized(lock) {
            if (!running || activeSite == null) {
                return
            }
            activeSite = null
            generation += 1L
            tunnelWorkers.queue.clear()
            sockets.toList()
        }
        staleSockets.forEach(::closeTracked)
    }

    private fun acceptLoop(server: ServerSocket) {
        while (running) {
            val client = try {
                server.accept().apply { tcpNoDelay = true }
            } catch (_: SocketException) {
                if (running) close()
                return
            } catch (_: Exception) {
                if (running) close()
                return
            }
            val context = synchronized(lock) {
                val site = activeSite
                if (!running || site.isNullOrBlank() || !safeTorReady()) {
                    null
                } else {
                    sockets.add(client)
                    SiteContext(site, identityNonce, generation)
                }
            }
            if (context == null) {
                runCatching { client.close() }
                continue
            }
            try {
                handshakeWorkers.execute { handleClient(client, context) }
            } catch (_: RejectedExecutionException) {
                closeTracked(client)
            }
        }
    }

    @Suppress("ReturnCount")
    private fun handleClient(client: Socket, context: SiteContext) {
        var upstream: Socket? = null
        var handedOff = false
        var tunnelSlotReserved = false
        val slotReleased = AtomicBoolean(false)
        val releaseSlot = { if (slotReleased.compareAndSet(false, true)) tunnelSlots.release() }
        try {
            client.soTimeout = HANDSHAKE_TIMEOUT_MS
            val clientInput = client.getInputStream()
            val clientOutput = client.getOutputStream()
            if (!negotiateLocalClient(clientInput, clientOutput)) {
                return
            }
            val request = readConnectRequest(clientInput, clientOutput) ?: return
            if (!isCurrent(context)) return
            if (!tunnelSlots.tryAcquire()) {
                writeFailureReply(clientOutput, GENERAL_FAILURE)
                return
            }
            tunnelSlotReserved = true
            val establishedUpstream = openTorConnection(context, request, clientOutput) ?: return
            upstream = establishedUpstream
            if (!startTunnel(client, establishedUpstream, context, releaseSlot)) {
                return
            }
            handedOff = true
            tunnelSlotReserved = false
            upstream = null
        } catch (_: Exception) {
            upstream?.let(::closeTracked)
        } finally {
            if (!handedOff) closeTracked(client)
            upstream?.let(::closeTracked)
            if (tunnelSlotReserved) releaseSlot()
        }
    }

    private fun negotiateLocalClient(
        input: java.io.InputStream,
        output: java.io.OutputStream,
    ): Boolean {
        val greeting = readExact(input, SOCKS_GREETING_HEADER_BYTES)
        val methodCount = greeting[1].toInt() and 0xff
        val validGreeting = (greeting[0].toInt() and 0xff) == SOCKS_VERSION && methodCount > 0
        val methods = if (validGreeting) readExact(input, methodCount) else byteArrayOf()
        val selectedMethod = if (NO_AUTH_METHOD.toByte() in methods) {
            NO_AUTH_METHOD
        } else {
            NO_ACCEPTABLE_METHOD
        }
        output.write(byteArrayOf(SOCKS_VERSION.toByte(), selectedMethod.toByte()))
        output.flush()
        return selectedMethod == NO_AUTH_METHOD
    }

    private fun readConnectRequest(
        input: java.io.InputStream,
        output: java.io.OutputStream,
    ): SocksMessage? {
        val request = readSocksMessage(input)
        if (request.commandOrReply != CONNECT_COMMAND) {
            writeFailureReply(output, COMMAND_NOT_SUPPORTED)
            return null
        }
        if (request.raw.takeLast(2).all { it == 0.toByte() }) {
            writeFailureReply(output, GENERAL_FAILURE)
            return null
        }
        return request
    }

    @Suppress("ReturnCount")
    private fun openTorConnection(
        context: SiteContext,
        request: SocksMessage,
        clientOutput: java.io.OutputStream,
    ): Socket? {
        val upstream = Socket()
        try {
            upstream.tcpNoDelay = true
            upstream.connect(InetSocketAddress(LOOPBACK, torPort), UPSTREAM_CONNECT_TIMEOUT_MS)
            upstream.soTimeout = HANDSHAKE_TIMEOUT_MS
            val registered = synchronized(lock) {
                if (isCurrentLocked(context) && safeTorReady()) {
                    sockets.add(upstream)
                    true
                } else {
                    false
                }
            }
            if (!registered) {
                closeTracked(upstream)
                return null
            }

            authenticateTorConnection(upstream, context)
            val torInput = upstream.getInputStream()
            val torOutput = upstream.getOutputStream()
            torOutput.write(request.raw)
            torOutput.flush()
            val reply = readSocksMessage(torInput)
            clientOutput.write(reply.raw)
            clientOutput.flush()
            if (reply.commandOrReply == SUCCEEDED_REPLY && isCurrent(context)) {
                return upstream
            }
            closeTracked(upstream)
            return null
        } catch (error: Exception) {
            closeTracked(upstream)
            throw error
        }
    }

    private fun authenticateTorConnection(upstream: Socket, context: SiteContext) {
        val torInput = upstream.getInputStream()
        val torOutput = upstream.getOutputStream()
        // Keep the site name out of the local Tor daemon's SOCKS logs. The HMAC
        // is stable for one site/session and differs across sites/sessions.
        val username = isolationUsername(context)
        val password = context.nonce.toByteArray(StandardCharsets.US_ASCII)
        val usernameValid = username.isNotEmpty() && username.size <= MAX_SOCKS_CREDENTIAL_BYTES
        val passwordValid = password.isNotEmpty() && password.size <= MAX_SOCKS_CREDENTIAL_BYTES
        require(usernameValid && passwordValid)

        // Offer only RFC 1929 auth so Tor cannot select no-auth for this stream.
        torOutput.write(
            byteArrayOf(
                SOCKS_VERSION.toByte(),
                SINGLE_AUTH_METHOD_COUNT.toByte(),
                USERNAME_PASSWORD_METHOD.toByte(),
            ),
        )
        torOutput.flush()
        val method = readExact(torInput, SOCKS_METHOD_SELECTION_BYTES)
        val methodVersionMatches = (method[0].toInt() and 0xff) == SOCKS_VERSION
        val methodSelectionMatches = (method[1].toInt() and 0xff) == USERNAME_PASSWORD_METHOD
        check(methodVersionMatches && methodSelectionMatches) {
            "Tor SOCKS endpoint does not support isolation authentication."
        }

        val auth = ByteArrayOutputStream().apply {
            write(byteArrayOf(RFC1929_VERSION.toByte(), username.size.toByte()))
            write(username)
            write(password.size)
            write(password)
        }.toByteArray()
        torOutput.write(auth)
        torOutput.flush()
        val authReply = readExact(torInput, SOCKS_METHOD_SELECTION_BYTES)
        val authVersionMatches = (authReply[0].toInt() and 0xff) == RFC1929_VERSION
        val authSucceeded = authReply[1].toInt() == SOCKS_AUTH_SUCCESS
        check(authVersionMatches && authSucceeded) {
            "Tor SOCKS isolation authentication failed."
        }
    }

    private fun startTunnel(client: Socket, upstream: Socket, context: SiteContext, releaseSlot: () -> Unit): Boolean {
        client.soTimeout = SOCKET_NO_TIMEOUT
        upstream.soTimeout = SOCKET_NO_TIMEOUT
        val remainingDirections = AtomicInteger(TUNNEL_DIRECTION_COUNT)
        val closePair = {
            closeTracked(client)
            closeTracked(upstream)
        }
        val pumpsSubmitted = synchronized(lock) {
            if (!isCurrentLocked(context) || !safeTorReady()) false else try {
                tunnelWorkers.execute { pump(client, upstream, remainingDirections, closePair, releaseSlot) }
                tunnelWorkers.execute { pump(upstream, client, remainingDirections, closePair, releaseSlot) }
                true
            } catch (_: RejectedExecutionException) {
                closePair()
                releaseSlot()
                false
            }
        }
        return pumpsSubmitted
    }

    private fun pump(source: Socket,
        destination: Socket,
        remainingDirections: AtomicInteger,
        closePair: () -> Unit,
        releaseSlot: () -> Unit,
    ) {
        try {
            val input = source.getInputStream()
            val output = destination.getOutputStream()
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) {
                    break
                }
                output.write(buffer, 0, count)
                output.flush()
            }
            runCatching { destination.shutdownOutput() }
        } catch (_: Exception) {
            closePair()
        } finally {
            if (remainingDirections.decrementAndGet() == 0) {
                closePair()
                releaseSlot()
            }
        }
    }

    private fun isolationUsername(context: SiteContext): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(context.nonce.toByteArray(StandardCharsets.US_ASCII), "HmacSHA256"))
        val digest = mac.doFinal(context.site.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { value ->
            "%02x".format(Locale.ROOT, value.toInt() and 0xff)
        }.toByteArray(StandardCharsets.US_ASCII)
    }

    private fun isCurrent(context: SiteContext): Boolean {
        val current = synchronized(lock) { isCurrentLocked(context) }
        return current && safeTorReady()
    }

    private fun isCurrentLocked(context: SiteContext): Boolean =
        running && generation == context.generation && activeSite == context.site && identityNonce == context.nonce

    private fun isRunningAndReady(): Boolean = running && safeTorReady()

    private fun safeTorReady(): Boolean = runCatching(isTorReady).getOrDefault(false)

    @Suppress("ThrowsCount")
    private fun readSocksMessage(input: java.io.InputStream): SocksMessage {
        val header = readExact(input, 4)
        if ((header[0].toInt() and 0xff) != SOCKS_VERSION || header[2].toInt() != 0) {
            throw IllegalStateException("Invalid SOCKS5 message.")
        }
        val address = when (header[3].toInt() and 0xff) {
            IPV4_ADDRESS -> readExact(input, 4)
            DOMAIN_ADDRESS -> {
                val length = readExact(input, 1)
                val size = length[0].toInt() and 0xff
                if (size == 0) {
                    throw IllegalStateException("Empty SOCKS5 destination host.")
                }
                byteArrayOf(length[0]) + readExact(input, size)
            }
            IPV6_ADDRESS -> readExact(input, 16)
            else -> throw IllegalStateException("Unsupported SOCKS5 address type.")
        }
        val port = readExact(input, 2)
        // A successful Tor SOCKS reply may legally carry a zero BND.PORT.
        return SocksMessage(header[1].toInt() and 0xff, header + address + port)
    }

    private fun readExact(input: java.io.InputStream, size: Int): ByteArray {
        require(size in 1..65_535)
        val bytes = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val count = input.read(bytes, offset, size - offset)
            if (count < 0) {
                throw EOFException("SOCKS5 peer closed during handshake.")
            }
            offset += count
        }
        return bytes
    }

    private fun writeFailureReply(output: java.io.OutputStream, reply: Int) {
        output.write(byteArrayOf(SOCKS_VERSION.toByte(), reply.toByte(), 0, IPV4_ADDRESS.toByte(), 0, 0, 0, 0, 0, 0))
        output.flush()
    }

    private fun closeTracked(socket: Socket) {
        sockets.remove(socket)
        runCatching { socket.close() }
    }

    override fun close() {
        val staleSockets: List<Socket>
        val server: ServerSocket?
        synchronized(lock) {
            if (closed) {
                return
            }
            closed = true
            running = false
            activeSite = null
            generation += 1L
            staleSockets = sockets.toList()
            sockets.clear()
            tunnelWorkers.queue.clear()
            server = listener
            listener = null
            localPort = 0
        }
        runCatching { server?.close() }
        staleSockets.forEach { runCatching { it.close() } }
        handshakeWorkers.shutdownNow()
        tunnelWorkers.shutdownNow()
    }

    private fun randomToken(): String {
        val bytes = ByteArray(32)
        SECURE_RANDOM.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
    }

    private companion object {
        const val SOCKS_VERSION = 5
        const val MIN_PORT = 1
        const val MAX_PORT = 65_535
        const val SOCKS_GREETING_HEADER_BYTES = 2
        const val SOCKS_METHOD_SELECTION_BYTES = 2
        const val SINGLE_AUTH_METHOD_COUNT = 1
        const val MAX_SOCKS_CREDENTIAL_BYTES = 255
        const val SOCKS_AUTH_SUCCESS = 0
        const val SOCKET_NO_TIMEOUT = 0
        const val TUNNEL_DIRECTION_COUNT = 2
        const val RFC1929_VERSION = 1
        const val NO_AUTH_METHOD = 0
        const val USERNAME_PASSWORD_METHOD = 2
        const val NO_ACCEPTABLE_METHOD = 0xff
        const val CONNECT_COMMAND = 1
        const val COMMAND_NOT_SUPPORTED = 7
        const val GENERAL_FAILURE = 1
        const val SUCCEEDED_REPLY = 0
        const val IPV4_ADDRESS = 1
        const val DOMAIN_ADDRESS = 3
        const val IPV6_ADDRESS = 4
        const val ACCEPT_BACKLOG = 32
        const val HANDSHAKE_CORE_THREADS = 2
        const val MAX_HANDSHAKE_THREADS = 8
        const val MAX_QUEUED_HANDSHAKES = 64
        const val MAX_TUNNEL_WORKER_THREADS = 48
        const val MAX_QUEUED_TUNNEL_PUMPS = 128
        const val HANDSHAKE_TIMEOUT_MS = 10_000
        const val UPSTREAM_CONNECT_TIMEOUT_MS = 5_000
        const val COPY_BUFFER_BYTES = 16 * 1024
        val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val SECURE_RANDOM = SecureRandom()
    }
}

/** eTLD+1 resolver backed by Guava's Public Suffix List data, including private suffixes. */
@Suppress("MagicNumber", "ReturnCount")
internal object GuestTorSiteKey {
    private const val IPV4_PART_COUNT = 4
    private const val IPV4_MIN_VALUE = 0
    private const val IPV4_MAX_VALUE = 255

    fun fromUri(rawUri: String): String? {
        val trimmedUri = rawUri.trim()
        val scheme = trimmedUri.substringBefore(':', "").lowercase(Locale.ROOT)
        if (scheme == "blob") {
            val innerUri = trimmedUri.substringAfter(':', "").substringBefore('#')
            return fromUri(innerUri)
        }
        if (scheme != "http" && scheme != "https") return null

        val parsed = runCatching { URL(trimmedUri) }.getOrNull() ?: return null
        val host = parsed.host.removePrefix("[").removeSuffix("]").trimEnd('.').lowercase(Locale.ROOT)
        if (host.isEmpty()) return null
        val asciiHost = if (host.contains(':')) {
            host
        } else {
            runCatching { IDN.toASCII(host) }.getOrNull() ?: return null
        }
        if (asciiHost.isEmpty()) return null

        return when {
            asciiHost.contains(':') -> asciiHost
            isIpv4Literal(asciiHost) -> asciiHost
            asciiHost == "onion" || asciiHost.endsWith(".onion") -> asciiHost
            else -> runCatching {
                val domain = InternetDomainName.from(asciiHost)
                if (domain.isUnderPublicSuffix) domain.topPrivateDomain().toString() else asciiHost
            }.getOrDefault(asciiHost)
        }
    }

    private fun isIpv4Literal(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != IPV4_PART_COUNT) return false
        return parts.all(::isIpv4Part)
    }

    private fun isIpv4Part(part: String): Boolean {
        val value = part.toIntOrNull() ?: return false
        val numeric = part.isNotEmpty() && part.all(Char::isDigit)
        val inRange = value in IPV4_MIN_VALUE..IPV4_MAX_VALUE
        return numeric && inRange
    }
}
