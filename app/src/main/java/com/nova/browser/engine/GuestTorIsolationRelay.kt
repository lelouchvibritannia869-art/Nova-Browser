package com.nova.browser.engine

import com.google.common.net.InternetDomainName
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.net.InetAddress
import java.net.IDN
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.security.MessageDigest
import java.util.Locale
import java.util.Base64
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Authenticated HTTP proxy front-end for Guest GeckoView. The browser uses
 * per-session Basic proxy credentials; the relay authenticates to Tor's SOCKS5
 * endpoint with HMAC-derived per-site credentials. HTTP hostnames are sent to
 * Tor as SOCKS domain addresses so DNS resolution remains remote.
 */
@Suppress("TooManyFunctions", "MagicNumber")
internal data class GuestTorNavigationStart(val allowed: Boolean, val token: Long?)

internal class GuestTorIsolationRelay(
    private val torPort: Int,
    private val writeTimeoutMs: Long = WRITE_TIMEOUT_MS,
    private val isTorReady: () -> Boolean,
) : Closeable {
    private data class SiteContext(val site: String, val nonce: String, val generation: Long)
    private data class PendingSiteNavigation(
        val token: Long,
        val targetSite: String?,
        val previousSite: String?,
        val previousNonce: String,
    )
    private data class SocksMessage(val commandOrReply: Int, val raw: ByteArray)
    private data class HttpRequest(val method: String, val target: String, val version: String, val headers: List<Pair<String, String>>)
    private class HttpRequestParseException(message: String) : java.io.IOException(message)
    private data class HttpTarget(val host: String, val port: Int, val originForm: String)

    private val lock = Any()
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val activeTunnelReleases = ConcurrentHashMap.newKeySet<Runnable>()
    private val threadIds = AtomicInteger()
    private val tunnelSlots = java.util.concurrent.Semaphore(MAX_ACTIVE_TUNNELS)
    // Unauthenticated loopback clients get a bounded, separate admission budget.
    // Sixteen short-lived header slots support normal parallel browser fetches while
    // the strict header deadline prevents unrelated local apps from holding them indefinitely.
    private val unauthenticatedSlots = java.util.concurrent.Semaphore(MAX_UNAUTHENTICATED_ADMISSIONS)
    private val handshakeSlots = java.util.concurrent.Semaphore(MAX_HANDSHAKE_ADMISSIONS)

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
    private val writeTimeoutScheduler = Executors.newSingleThreadScheduledExecutor(
        ThreadFactory { task -> Thread(task, "Nova-Guest-Tor-Write-Deadline").apply { isDaemon = true } },
    )
    private var listener: ServerSocket? = null
    private var readinessWatchdog: ScheduledFuture<*>? = null
    private var activeSite: String? = null
    private var pendingSiteNavigation: PendingSiteNavigation? = null
    private var closed = false
    private var identityNonce: String = randomToken()
    private var generation = 0L
    private val rsaAuthenticator = GuestTorRsaRelayAuthenticator()
    private var clientUsername: ByteArray? = null
    private var clientPassword: ByteArray? = null

    init {
        require(writeTimeoutMs > 0L) { "Tunnel write deadline must be positive." }
    }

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
        val credentials = GuestTorRsaClientSession().use { it.authenticate(rsaAuthenticator) }
        clientUsername = credentials.username.toByteArray(StandardCharsets.US_ASCII)
        clientPassword = credentials.password.toByteArray(StandardCharsets.US_ASCII)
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
        readinessWatchdog = writeTimeoutScheduler.scheduleWithFixedDelay(
            { if (running && !safeTorReady()) invalidate() },
            READINESS_CHECK_MS,
            READINESS_CHECK_MS,
            TimeUnit.MILLISECONDS,
        )
        localPort
    }

    fun clientCredentialsOrNull(): GuestTorProxyCredentials? {
        return synchronized(lock) {
            val username = clientUsername
            val password = clientPassword
            if (!running || closed || username == null || password == null) {
                null
            } else {
                GuestTorProxyCredentials(
                    username.toString(StandardCharsets.US_ASCII),
                    password.toString(StandardCharsets.US_ASCII),
                )
            }
        }
    }

    /**
     * Begin a top-level navigation without losing the prior site's identity if
     * Gecko later cancels, fails, redirects, or turns the request into a download.
     * Redirects replace the pending destination while preserving the original
     * pre-navigation identity. The caller commits only after the replacement
     * document completes successfully, or rolls back on failure/cancellation/download.
     */
    @Suppress("ReturnCount")
    fun beginSiteNavigation(uri: String, isRedirect: Boolean = false): GuestTorNavigationStart {
        val scheme = uri.substringBefore(':', "").lowercase(Locale.ROOT)
        val aboutPage = uri.substringAfter(':', "").substringBefore('#').substringBefore('?')
        if (scheme == "about" && aboutPage.equals("blank", ignoreCase = true)) {
            return synchronized(lock) {
                if (!running || closed || !safeTorReady()) GuestTorNavigationStart(false, null)
                else GuestTorNavigationStart(true, pendingSiteNavigation?.token)
            }
        }
        val targetSite = if (scheme == "http" || scheme == "https" || scheme == "blob") {
            GuestTorSiteKey.fromUri(uri) ?: return GuestTorNavigationStart(false, null)
        } else {
            null
        }
        val transition = synchronized(lock) {
            if (!running || closed || !safeTorReady()) return GuestTorNavigationStart(false, null)
            val pending = pendingSiteNavigation
            if (pending == null && activeSite == targetSite) {
                return GuestTorNavigationStart(true, null)
            }
            // Only Gecko-confirmed redirects extend the current navigation. A
            // second user/history navigation, even to the same site, supersedes
            // the pending transaction and receives a fresh token so late events
            // from the first request cannot commit or cancel it.
            if (isRedirect && pending != null && pending.targetSite == targetSite) {
                return GuestTorNavigationStart(true, pending.token)
            }
            // Keep the document transition pending while each proxy request is
            // classified by its actual destination host. Pending requests never
            // rewrite the active document's site identity.
            val previousSite = pending?.previousSite ?: activeSite
            val previousNonce = pending?.previousNonce ?: identityNonce
            if (!advanceGenerationLocked()) return GuestTorNavigationStart(false, null)
            val token = generation
            pendingSiteNavigation = PendingSiteNavigation(token, targetSite, previousSite, previousNonce)
            token to snapshotSockets()
        }
        transition.second.forEach(::closeTracked)
        return GuestTorNavigationStart(true, transition.first)
    }

    /** Commit the pending site identity after the replacement document completes. */
    internal fun commitSiteNavigation(token: Long?): Boolean {
        if (token == null) return true
        return synchronized(lock) {
            val pending = pendingSiteNavigation ?: return@synchronized false
            if (pending.token != token) return@synchronized false
            activeSite = pending.targetSite
            pendingSiteNavigation = null
            true
        }
    }

    /** Restore the exact previous site identity if the navigation did not commit. */
    internal fun cancelSiteNavigation(token: Long?): Boolean {
        if (token == null) return false
        val staleSockets = synchronized(lock) {
            val pending = pendingSiteNavigation ?: return false
            if (pending.token != token) return false
            activeSite = pending.previousSite
            identityNonce = pending.previousNonce
            if (!advanceGenerationLocked()) return false
            pendingSiteNavigation = null
            snapshotSockets()
        }
        staleSockets.forEach(::closeTracked)
        return true
    }

    /**
     * Permanently invalidate this relay generation when Tor readiness is lost.
     * Recovery must construct and authenticate a fresh relay instance.
     */
    fun invalidate() = close()

    internal fun isRunningForTests(): Boolean = running && !closed

    /** Immediate activation helper for tests and non-Gecko callers. */
    fun activateSiteForUri(uri: String): Boolean {
        val navigation = beginSiteNavigation(uri)
        if (!navigation.allowed) return false
        return navigation.token?.let(::commitSiteNavigation) ?: true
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
            pendingSiteNavigation = null
            activeSite = normalized
            if (!advanceGenerationLocked()) return false
            snapshotSockets()
        }
        staleSockets.forEach(::closeTracked)
        return isRunningAndReady()
    }

    /** Rotates all site credentials atomically and terminates streams on old circuits. */
    fun rotateIdentity(): Boolean {
        var replacementCredentials: GuestTorProxyCredentials? = null
        val staleSockets = synchronized(lock) {
            if (!running || closed) return false

            // Revoke the previous credentials before doing any fallible crypto.
            // If RSA rotation or the new handshake fails, the relay has no valid
            // credentials and therefore cannot continue accepting authenticated traffic.
            clientUsername?.fill(0)
            clientPassword?.fill(0)
            clientUsername = null
            clientPassword = null
            pendingSiteNavigation = null
            identityNonce = randomToken()
            if (!advanceGenerationLocked()) return false
            val stale = snapshotSockets()

            if (rsaAuthenticator.rotateRelayIdentity()) {
                replacementCredentials = runCatching {
                    GuestTorRsaClientSession().use { it.authenticate(rsaAuthenticator) }
                }.getOrNull()
            }
            replacementCredentials?.let { credentials ->
                clientUsername = credentials.username.toByteArray(StandardCharsets.US_ASCII)
                clientPassword = credentials.password.toByteArray(StandardCharsets.US_ASCII)
            }
            stale
        }
        staleSockets.forEach(::closeTracked)
        return replacementCredentials != null
    }

    internal fun activeSiteForTests(): String? = synchronized(lock) { activeSite }
    internal fun unauthenticatedAdmissionLimitForTests(): Int = MAX_UNAUTHENTICATED_ADMISSIONS
    internal fun activeTunnelReservationsForTests(): Int = MAX_ACTIVE_TUNNELS - tunnelSlots.availablePermits()
    internal fun activeHandshakeReservationsForTests(): Int = MAX_HANDSHAKE_ADMISSIONS - handshakeSlots.availablePermits()
    internal fun activeUnauthenticatedReservationsForTests(): Int =
        MAX_UNAUTHENTICATED_ADMISSIONS - unauthenticatedSlots.availablePermits()
    internal fun activeTunnelReleaseCallbacksForTests(): Int = activeTunnelReleases.size
    internal fun listenerAddressForTests(): String? = synchronized(lock) { listener?.inetAddress?.hostAddress }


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
            if (!unauthenticatedSlots.tryAcquire()) {
                runCatching { client.close() }
                continue
            }
            if (!handshakeSlots.tryAcquire()) {
                unauthenticatedSlots.release()
                runCatching { client.close() }
                continue
            }
            val context = synchronized(lock) {
                // The first top-level navigation is admitted while pending; before any
                // approved site/navigation exists, the relay remains closed.
                if (!running || !safeTorReady() || (activeSite == null && pendingSiteNavigation == null)) {
                    null
                } else {
                    sockets.add(client)
                    SiteContext("", identityNonce, generation)
                }
            }
            if (context == null) {
                handshakeSlots.release()
                unauthenticatedSlots.release()
                runCatching { client.close() }
                continue
            }
            val preAuthReleased = AtomicBoolean(false)
            val releasePreAuth = {
                if (preAuthReleased.compareAndSet(false, true)) unauthenticatedSlots.release()
            }
            try {
                val headerDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(HEADER_DEADLINE_MS)
                handshakeWorkers.execute {
                    try {
                        handleClient(client, context, headerDeadline, releasePreAuth)
                    } finally {
                        releasePreAuth()
                        handshakeSlots.release()
                    }
                }
            } catch (_: RejectedExecutionException) {
                releasePreAuth()
                handshakeSlots.release()
                closeTracked(client)
            }
        }
    }

    @Suppress("ReturnCount", "TooGenericExceptionCaught")
    private fun handleClient(
        client: Socket,
        context: SiteContext,
        headerDeadline: Long,
        releasePreAuth: () -> Unit,
    ) {
        var upstream: Socket? = null
        var handedOff = false
        var tunnelSlotReserved = false
        val slotReleased = AtomicBoolean(false)
        val releaseSlotRef = AtomicReference<Runnable?>()
        val releaseSlotTask = Runnable {
            if (slotReleased.compareAndSet(false, true)) {
                releaseSlotRef.get()?.let(activeTunnelReleases::remove)
                tunnelSlots.release()
            }
        }
        val releaseSlot = { releaseSlotTask.run() }
        try {
            val clientInput = client.getInputStream()
            val clientOutput = client.getOutputStream()
            var request = try {
                readHttpRequest(clientInput) {
                    val remainingNanos = headerDeadline - System.nanoTime()
                    if (remainingNanos <= 0) throw SocketTimeoutException("HTTP proxy header deadline exceeded.")
                    val leftMillis = TimeUnit.NANOSECONDS.toMillis(remainingNanos).coerceAtLeast(1L)
                    client.soTimeout = leftMillis.toInt()
                }
            } catch (_: HttpRequestParseException) {
                writeHttpError(clientOutput, 400, "Bad Request")
                return
            } catch (_: EOFException) {
                writeHttpError(clientOutput, 400, "Bad Request")
                return
            } catch (_: SocketTimeoutException) {
                writeHttpError(clientOutput, 408, "Request Timeout")
                return
            } ?: return
            client.soTimeout = HANDSHAKE_TIMEOUT_MS
            if (!hasValidProxyAuthorization(request.headers)) {
                writeProxyAuthRequired(clientOutput)
                return
            }
            // Drop the authenticated secret header immediately; it is never needed
            // for destination validation or upstream request rewriting.
            request = request.copy(headers = request.headers.filterNot {
                it.first.equals("Proxy-Authorization", ignoreCase = true)
            })
            releasePreAuth()
            if (!isCurrent(context)) {
                writeHttpError(clientOutput, 503, "Service Unavailable")
                return
            }
            val target = parseHttpTarget(request) ?: run {
                writeHttpError(clientOutput, 400, "Bad Request")
                return
            }
            if (!validateHostHeader(request, target)) {
                writeHttpError(clientOutput, 400, "Bad Request")
                return
            }
            // The relay sees proxy destinations, not Gecko's document identity.
            // Derive a stable eTLD+1 key from the actual destination. Requests to
            // the same destination share this key regardless of their source document;
            // this is destination-site isolation, not top-level-site partitioning.
            val destinationSite = GuestTorSiteKey.fromHost(target.host) ?: run {
                writeHttpError(clientOutput, 400, "Bad Request")
                return
            }
            val requestContext = context.copy(site = destinationSite)
            // Plain HTTP: forward only the first request's body. A reused connection would
            // otherwise send the next request, proxy credentials included, to this origin.
            var clientByteLimit: Long? = null
            val plainHttp = !request.method.equals("CONNECT", ignoreCase = true)
            val contentLengths = request.headers.filter { it.first.equals("Content-Length", ignoreCase = true) }
            val transferEncoded = request.headers.any { it.first.equals("Transfer-Encoding", ignoreCase = true) }
            val websocketIntent = hasWebSocketUpgradeIntent(request.headers)
            val websocketUpgrade = isWebSocketUpgrade(request)
            // An attempted but invalid upgrade is not ordinary HTTP. Reject it before
            // opening a Tor stream so malformed handshakes cannot reach an origin.
            if (websocketIntent && !websocketUpgrade) {
                writeHttpError(clientOutput, 400, "Bad Request")
                return
            }
            if (!plainHttp && (contentLengths.isNotEmpty() || transferEncoded || request.headers.any {
                    it.first.equals("Expect", ignoreCase = true) || it.first.equals("Upgrade", ignoreCase = true)
                }) || (plainHttp && transferEncoded) || (websocketUpgrade && request.headers.any {
                    it.first.equals("Expect", ignoreCase = true)
                })) {
                writeHttpError(clientOutput, 400, "Bad Request")
                return
            }
            if (plainHttp) {
                val length = when {
                    contentLengths.isEmpty() -> 0L
                    contentLengths.size != 1 -> null
                    !CONTENT_LENGTH.matches(contentLengths.single().second) -> null
                    else -> contentLengths.single().second.toLongOrNull()
                }
                if (length == null || length < 0 || (websocketUpgrade && length != 0L)) {
                    writeHttpError(clientOutput, 400, "Bad Request")
                    return
                }
                if (length > MAX_HTTP_REQUEST_BODY_BYTES) {
                    writeHttpError(clientOutput, 413, "Payload Too Large")
                    return
                }
                clientByteLimit = if (websocketUpgrade) null else length
            }
            if (!tunnelSlots.tryAcquire()) {
                writeHttpError(clientOutput, 503, "Service Unavailable")
                return
            }
            tunnelSlotReserved = true
            // Register only after a permit is acquired; rejected requests must not
            // leave stale release callbacks or inflate the semaphore during shutdown.
            releaseSlotRef.set(releaseSlotTask)
            activeTunnelReleases.add(releaseSlotTask)
            val establishedUpstream = openTorConnection(requestContext, buildSocksConnectRequest(target.host, target.port))
            if (establishedUpstream == null) {
                writeHttpError(clientOutput, 502, "Bad Gateway")
                return
            }
            upstream = establishedUpstream
            val isConnect = request.method.equals("CONNECT", ignoreCase = true)
            if (!isConnect) {
                establishedUpstream.getOutputStream().write(rewriteHttpRequest(request, target, websocketUpgrade))
                establishedUpstream.getOutputStream().flush()
            }
            val connectStartGate = if (isConnect) CountDownLatch(1) else null
            val abortConnectStart = if (isConnect) AtomicBoolean(false) else null
            val tunnelStarted = startTunnel(
                client,
                establishedUpstream,
                requestContext,
                clientByteLimit,
                releaseSlot,
                connectStartGate,
                abortConnectStart,
            )
            // startTunnel owns the reservation once called: submitted pumps or its
            // rejection path release it. The outer finally must not release it again.
            tunnelSlotReserved = false
            if (!tunnelStarted) return
            if (isConnect) {
                try {
                    writeHttpResponse(
                        clientOutput,
                        listOf("HTTP/1.1 200 Connection Established", "Proxy-Agent: Nova"),
                    )
                } catch (error: Exception) {
                    abortConnectStart?.set(true)
                    throw error
                } finally {
                    // Both pumps were admitted, but neither may forward bytes until
                    // the CONNECT success response has been fully written and flushed.
                    connectStartGate?.countDown()
                }
            }
            handedOff = true
            upstream = null
        } catch (_: Exception) {
            // Fail closed without logging proxy credentials, headers, or requested destinations.
        } finally {
            if (!handedOff) closeTracked(client)
            upstream?.let(::closeTracked)
            if (tunnelSlotReserved) releaseSlot()
        }
    }

    /**
     * Reads exactly one bounded HTTP/1.x header block. CR and LF are accepted
     * only as CRLF pairs; this intentionally rejects tolerant-parser variants
     * that can disagree with an upstream HTTP implementation.
     */
    private fun readHttpRequest(input: java.io.InputStream, beforeRead: () -> Unit): HttpRequest? {
        val bytes = ByteArrayOutputStream()
        var previousWasCr = false
        var last1 = -1
        var last2 = -1
        var last3 = -1
        var complete = false
        while (bytes.size() < MAX_HTTP_HEADER_BYTES) {
            beforeRead()
            val next = input.read()
            if (next < 0) {
                if (bytes.size() == 0) return null
                throw EOFException("HTTP proxy client closed during headers.")
            }
            if (previousWasCr && next != LF) {
                throw HttpRequestParseException("Bare CR in HTTP proxy headers.")
            }
            if (next == LF && !previousWasCr) {
                throw HttpRequestParseException("Bare LF in HTTP proxy headers.")
            }
            bytes.write(next)
            previousWasCr = next == CR
            if (last3 == CR && last2 == LF && last1 == CR && next == LF) {
                complete = true
                break
            }
            last3 = last2
            last2 = last1
            last1 = next
        }
        if (!complete) throw HttpRequestParseException("HTTP proxy headers exceed the configured limit.")
        val lines = String(bytes.toByteArray(), StandardCharsets.ISO_8859_1)
            .removeSuffix("\r\n\r\n").split("\r\n")
        if (lines.size !in 1..(MAX_HTTP_HEADER_COUNT + 1)) {
            throw HttpRequestParseException("Too many HTTP proxy headers.")
        }
        val requestLine = lines.firstOrNull()?.split(' ', limit = 3)
            ?: throw HttpRequestParseException("Missing HTTP proxy request line.")
        if (requestLine.size != 3 || !HTTP_TOKEN.matches(requestLine[0]) ||
            requestLine[1].isEmpty() || requestLine[1].any { it !in VISIBLE_ASCII } ||
            !isAllowedMethod(requestLine[0])
        ) throw HttpRequestParseException("Invalid HTTP proxy request line.")
        if (requestLine[2] != "HTTP/1.1" && requestLine[2] != "HTTP/1.0") {
            throw HttpRequestParseException("Unsupported HTTP proxy version.")
        }
        val headers = lines.drop(1).map { line ->
            if (line.isEmpty() || line.first().isWhitespace()) {
                throw HttpRequestParseException("Folded or empty HTTP proxy header line.")
            }
            val separator = line.indexOf(':')
            if (separator <= 0) throw HttpRequestParseException("Malformed HTTP proxy header.")
            val name = line.substring(0, separator)
            if (!HTTP_TOKEN.matches(name)) throw HttpRequestParseException("Malformed HTTP proxy header name.")
            val rawValue = line.substring(separator + 1)
            if (rawValue.any { (it.code < 0x20 && it != '\t') || it.code == 0x7f }) {
                throw HttpRequestParseException("Invalid control byte in HTTP proxy header.")
            }
            name to rawValue.trim(' ', '\t')
        }
        if (headers.count { it.first.equals("Host", ignoreCase = true) } > 1) {
            throw HttpRequestParseException("Duplicate Host headers are not accepted.")
        }
        if (nominatesFramingHeader(headers)) {
            throw HttpRequestParseException("Connection header must not nominate framing or routing headers.")
        }
        return HttpRequest(requestLine[0], requestLine[1], requestLine[2], headers)
    }

    /** Methods are case-sensitive; TRACE/TRACK echo request headers and are never forwarded. */
    private fun isAllowedMethod(method: String): Boolean =
        !method.equals("TRACE", ignoreCase = true) && !method.equals("TRACK", ignoreCase = true) &&
            (!method.equals("CONNECT", ignoreCase = true) || method == "CONNECT")

    /** Stripping a nominated Content-Length or Host would desynchronize the origin from the client. */
    private fun nominatesFramingHeader(headers: List<Pair<String, String>>): Boolean =
        headers.filter { it.first.equals("Connection", ignoreCase = true) }
            .flatMap { it.second.split(',') }
            .any { it.trim().lowercase(Locale.ROOT) in FRAMING_HEADERS }

    private fun hasValidProxyAuthorization(headers: List<Pair<String, String>>): Boolean {
        val values = headers.filter { it.first.equals("Proxy-Authorization", ignoreCase = true) }
        if (values.size != 1) return false
        val value = values.single().second
        val separator = value.indexOf(' ')
        if (separator <= 0 || !value.substring(0, separator).equals("Basic", ignoreCase = true)) return false
        val token = value.substring(separator + 1)
        if (token.isEmpty() || token.length > MAX_PROXY_AUTHORIZATION_CHARS || token.any(Char::isWhitespace)) return false
        val supplied = runCatching { Base64.getDecoder().decode(token) }.getOrNull() ?: return false
        var expected: ByteArray? = null
        return try {
            expected = synchronized(lock) {
                if (!running) null
                else {
                    val username = clientUsername
                    val password = clientPassword
                    if (username == null || password == null) null
                    else username + byteArrayOf(COLON.toByte()) + password
                }
            }
            val expectedBytes = expected ?: return false
            supplied.size == expectedBytes.size && MessageDigest.isEqual(expectedBytes, supplied)
        } finally {
            supplied.fill(0)
            expected?.fill(0)
        }
    }

    private fun writeProxyAuthRequired(output: java.io.OutputStream) {
        writeHttpResponse(
            output,
            listOf(
                "HTTP/1.1 407 Proxy Authentication Required",
                "Proxy-Authenticate: Basic realm=\"Nova Guest Tor\"",
                "Connection: close",
                "Content-Length: 0",
            ),
        )
    }

    private fun writeHttpError(output: java.io.OutputStream, code: Int, reason: String) {
        writeHttpResponse(
            output,
            listOf("HTTP/1.1 $code $reason", "Connection: close", "Content-Length: 0"),
        )
    }

    private fun writeHttpResponse(output: java.io.OutputStream, headers: List<String>) {
        val response = headers.joinToString(separator = "\r\n", postfix = "\r\n\r\n")
        output.write(response.toByteArray(StandardCharsets.US_ASCII))
        output.flush()
    }

    private fun parseHttpTarget(request: HttpRequest): HttpTarget? {
        if (request.method.equals("CONNECT", ignoreCase = true)) {
            val authority = request.target
            val host: String
            val portText: String
            if (authority.startsWith("[")) {
                val end = authority.indexOf(']')
                if (end <= 1 || authority.getOrNull(end + 1) != ':' || ':' !in authority.substring(1, end)) return null
                host = authority.substring(1, end)
                portText = authority.substring(end + 2)
            } else {
                val separator = authority.lastIndexOf(':')
                if (separator <= 0 || authority.indexOf(':') != separator) return null
                host = authority.substring(0, separator)
                portText = authority.substring(separator + 1)
            }
            val port = parseProxyPort(portText) ?: return null
            val canonicalHost = canonicalizeProxyHost(host) ?: return null
            return HttpTarget(canonicalHost, port, "")
        }
        val uri = runCatching { URI(request.target) }.getOrNull() ?: return null
        if (!uri.scheme.equals("http", ignoreCase = true) || uri.rawUserInfo != null || uri.isOpaque || uri.rawFragment != null) return null
        val host = uri.host?.removePrefix("[")?.removeSuffix("]") ?: return null
        val canonicalHost = canonicalizeProxyHost(host) ?: return null
        val port = (if (uri.port == -1) HTTP_DEFAULT_PORT else uri.port).takeIf { it in MIN_PORT..MAX_PORT } ?: return null
        val path = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
        return HttpTarget(canonicalHost, port, path + (uri.rawQuery?.let { "?$it" } ?: ""))
    }

    /**
     * HTTP/1.1 requires exactly one Host field. For absolute-form proxy requests,
     * the field must identify the same authority as the request target; trusting
     * a contradictory Host value can route policy and origin handling differently.
     */
    private fun parseProxyPort(value: String): Int? {
        if (!PROXY_PORT.matches(value)) return null
        return value.toIntOrNull()?.takeIf { it in MIN_PORT..MAX_PORT }
    }

    private fun validateHostHeader(request: HttpRequest, target: HttpTarget): Boolean {
        val hostHeaders = request.headers.filter { it.first.equals("Host", ignoreCase = true) }
        if (hostHeaders.size > 1) return false
        if (hostHeaders.isEmpty()) return request.version == "HTTP/1.0"
        val isConnect = request.method.equals("CONNECT", ignoreCase = true)
        val defaultPort = if (isConnect) target.port else HTTP_DEFAULT_PORT
        val authority = parseHostAuthority(hostHeaders.single().second, defaultPort, requireExplicitPort = isConnect) ?: return false
        return authority.first == target.host && authority.second == target.port
    }

    private fun parseHostAuthority(
        value: String,
        defaultPort: Int,
        requireExplicitPort: Boolean,
    ): Pair<String, Int>? {
        if (value.isEmpty() || value.length > MAX_PROXY_HOST_CHARS + 8 ||
            value.any { it.isWhitespace() || it.code < 0x21 || it.code == 0x7f ||
                it == '/' || it == '@' || it == '%' || it == '\\' || it == '?' || it == '#' || it == ',' }
        ) return null

        val host: String
        val port: Int
        if (value.startsWith("[")) {
            val closingBracket = value.indexOf(']')
            if (closingBracket <= 1) return null
            host = value.substring(1, closingBracket)
            if (!host.contains(':')) return null
            val suffix = value.substring(closingBracket + 1)
            port = when {
                suffix.isEmpty() -> if (requireExplicitPort) return null else defaultPort
                suffix.startsWith(":") && suffix.length > 1 ->
                    parseProxyPort(suffix.substring(1)) ?: return null
                else -> return null
            }
        } else {
            val separator = value.indexOf(':')
            if (separator >= 0 && value.indexOf(':', separator + 1) >= 0) return null
            if (separator < 0) {
                if (requireExplicitPort) return null
                host = value
                port = defaultPort
            } else {
                host = value.substring(0, separator)
                port = parseProxyPort(value.substring(separator + 1)) ?: return null
            }
        }
        val canonicalHost = canonicalizeProxyHost(host) ?: return null
        return canonicalHost to port
    }

    private fun canonicalizeProxyHost(host: String): String? = GuestTorDestinationPolicy.canonicalize(host)

    private fun buildSocksConnectRequest(host: String, port: Int): ByteArray {
        require(port in MIN_PORT..MAX_PORT)
        val normalized = requireNotNull(canonicalizeProxyHost(host))
        val type: Int
        val address: ByteArray
        when {
            normalized.contains(':') -> {
                address = InetAddress.getByName(normalized).address
                require(address.size == IPV6_ADDRESS_BYTES)
                type = IPV6_ADDRESS
            }
            isIpv4Literal(normalized) -> {
                // Encode numeric octets directly. Never send a hostname to the platform resolver.
                address = normalized.split('.').map { it.toInt().toByte() }.toByteArray()
                require(address.size == IPV4_ADDRESS_BYTES)
                type = IPV4_ADDRESS
            }
            else -> {
                address = normalized.toByteArray(StandardCharsets.US_ASCII)
                require(address.isNotEmpty() && address.size <= MAX_SOCKS_CREDENTIAL_BYTES)
                type = DOMAIN_ADDRESS
            }
        }
        val prefix = if (type == DOMAIN_ADDRESS) {
            byteArrayOf(SOCKS_VERSION.toByte(), CONNECT_COMMAND.toByte(), 0, type.toByte(), address.size.toByte())
        } else byteArrayOf(SOCKS_VERSION.toByte(), CONNECT_COMMAND.toByte(), 0, type.toByte())
        return prefix + address + byteArrayOf((port ushr 8).toByte(), port.toByte())
    }

    private fun isIpv4Literal(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != IPV4_PART_COUNT) return false
        return parts.all { part ->
            val value = part.toIntOrNull()
            part.isNotEmpty() && part.all(Char::isDigit) && value != null && value in IPV4_MIN_VALUE..IPV4_MAX_VALUE
        }
    }

    private fun hasWebSocketUpgradeIntent(headers: List<Pair<String, String>>): Boolean =
        headers.any { it.first.equals("Upgrade", ignoreCase = true) } ||
            headers.filter { it.first.equals("Connection", ignoreCase = true) }
                .any { (_, value) -> value.split(',').any { it.trim().equals("Upgrade", ignoreCase = true) } }

    /** Strict RFC 6455 HTTP/1.1 client handshake admission; used for both limits and rewriting. */
    @Suppress("ReturnCount")
    private fun isWebSocketUpgrade(request: HttpRequest): Boolean {
        if (request.method != "GET" || request.version != "HTTP/1.1") return false
        val headers = request.headers
        val connectionHeaders = headers.filter { it.first.equals("Connection", ignoreCase = true) }
        if (connectionHeaders.isEmpty()) return false
        val connectionTokens = connectionHeaders.flatMap { (_, value) -> value.split(',') }.map { it.trim() }
        if (connectionTokens.any { !HTTP_TOKEN.matches(it) } ||
            connectionTokens.count { it.equals("Upgrade", ignoreCase = true) } != 1
        ) return false
        if (connectionTokens.any {
                it.equals("Host", ignoreCase = true) || it.equals("Sec-WebSocket-Key", ignoreCase = true) ||
                    it.equals("Sec-WebSocket-Version", ignoreCase = true)
            }) return false

        val upgradeHeaders = headers.filter { it.first.equals("Upgrade", ignoreCase = true) }
        if (upgradeHeaders.size != 1 || !upgradeHeaders.single().second.equals("websocket", ignoreCase = true)) return false
        val keys = headers.filter { it.first.equals("Sec-WebSocket-Key", ignoreCase = true) }
        if (keys.size != 1) return false
        val key = keys.single().second
        val decodedKey = runCatching { Base64.getDecoder().decode(key) }.getOrNull() ?: return false
        if (decodedKey.size != 16 || Base64.getEncoder().encodeToString(decodedKey) != key) return false
        val versions = headers.filter { it.first.equals("Sec-WebSocket-Version", ignoreCase = true) }
        if (versions.size != 1 || versions.single().second != "13") return false
        val lengths = headers.filter { it.first.equals("Content-Length", ignoreCase = true) }
        if (lengths.size > 1 || (lengths.isNotEmpty() && lengths.single().second != "0")) return false
        if (headers.any { it.first.equals("Transfer-Encoding", ignoreCase = true) || it.first.equals("Expect", ignoreCase = true) }) {
            return false
        }
        return true
    }

    private fun rewriteHttpRequest(request: HttpRequest, target: HttpTarget, websocketUpgrade: Boolean): ByteArray {
        val output = StringBuilder()
        output.append(request.method).append(' ').append(target.originForm).append(' ').append(request.version).append("\r\n")
        val connectionNominated = request.headers.filter { it.first.equals("Connection", ignoreCase = true) }
            .flatMap { it.second.split(',') }
            .map { it.trim().lowercase(Locale.ROOT) }
            .toSet()
        request.headers.forEach { (name, value) ->
            val lower = name.lowercase(Locale.ROOT)
            if (lower == "host") return@forEach
            if (lower.startsWith("proxy-") || lower in connectionNominated ||
                lower in HOP_BY_HOP_HEADERS || (lower == "connection" && !websocketUpgrade) ||
                (lower == "upgrade" && !websocketUpgrade)
            ) return@forEach
            output.append(name).append(": ").append(value).append("\r\n")
        }
        val hostForHeader = if (target.host.contains(':')) "[${target.host}]" else target.host
        val hostHeader = if (target.port == HTTP_DEFAULT_PORT) hostForHeader else "$hostForHeader:${target.port}"
        output.append("Host: ").append(hostHeader).append("\r\n")
        if (websocketUpgrade) {
            output.append("Connection: Upgrade\r\nUpgrade: websocket\r\n")
        } else {
            output.append("Connection: close\r\n")
        }
        output.append("\r\n")
        return output.toString().toByteArray(StandardCharsets.ISO_8859_1)
    }

    private fun openTorConnection(context: SiteContext, request: ByteArray): Socket? {
        val upstream = Socket()
        try {
            upstream.tcpNoDelay = true
            upstream.connect(InetSocketAddress(LOOPBACK, torPort), UPSTREAM_CONNECT_TIMEOUT_MS)
            upstream.soTimeout = HANDSHAKE_TIMEOUT_MS
            val registered = synchronized(lock) {
                if (isCurrentLocked(context) && safeTorReady()) { sockets.add(upstream); true } else false
            }
            if (!registered) { closeTracked(upstream); return null }
            authenticateTorConnection(upstream, context)
            val torInput = upstream.getInputStream()
            val torOutput = upstream.getOutputStream()
            torOutput.write(request)
            torOutput.flush()
            val reply = readSocksMessage(torInput)
            if (reply.commandOrReply == SUCCEEDED_REPLY && isCurrent(context)) return upstream
            closeTracked(upstream)
            return null
        } catch (_: Exception) {
            closeTracked(upstream)
            return null
        }
    }

    private fun authenticateTorConnection(upstream: Socket, context: SiteContext) {
        val torInput = upstream.getInputStream()
        val torOutput = upstream.getOutputStream()
        // Tor's per-site SOCKS credentials are separate from the browser-facing
        // Basic credentials. Keep them out of logs and wipe every mutable copy.
        val username = isolationUsername(context)
        val password = context.nonce.toByteArray(StandardCharsets.US_ASCII)
        try {
            require(username.isNotEmpty() && username.size <= MAX_SOCKS_CREDENTIAL_BYTES &&
                password.isNotEmpty() && password.size <= MAX_SOCKS_CREDENTIAL_BYTES)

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

            val auth = ByteArray(3 + username.size + password.size)
            try {
                auth[0] = RFC1929_VERSION.toByte()
                auth[1] = username.size.toByte()
                username.copyInto(auth, 2)
                val passwordLengthOffset = 2 + username.size
                auth[passwordLengthOffset] = password.size.toByte()
                password.copyInto(auth, passwordLengthOffset + 1)
                torOutput.write(auth)
                torOutput.flush()
            } finally {
                auth.fill(0)
            }
            val authReply = readExact(torInput, SOCKS_METHOD_SELECTION_BYTES)
            val authVersionMatches = (authReply[0].toInt() and 0xff) == RFC1929_VERSION
            val authSucceeded = authReply[1].toInt() == SOCKS_AUTH_SUCCESS
            check(authVersionMatches && authSucceeded) {
                "Tor SOCKS isolation authentication failed."
            }
        } finally {
            username.fill(0)
            password.fill(0)
        }
    }

    private fun startTunnel(
        client: Socket,
        upstream: Socket,
        context: SiteContext,
        clientByteLimit: Long?,
        releaseSlot: () -> Unit,
        startGate: CountDownLatch? = null,
        abortBeforeStart: AtomicBoolean? = null,
    ): Boolean {
        client.soTimeout = TUNNEL_READINESS_POLL_MS
        upstream.soTimeout = TUNNEL_READINESS_POLL_MS
        val remainingDirections = AtomicInteger(TUNNEL_DIRECTION_COUNT)
        val closePair = {
            closeTracked(client)
            closeTracked(upstream)
        }
        val pumpsSubmitted = synchronized(lock) {
            if (!isCurrentLocked(context) || !safeTorReady()) {
                // No pump owns the slot on this branch, so release it here.
                releaseSlot()
                false
            } else {
                var submitted = 0
                try {
                    tunnelWorkers.execute {
                        runPumpAfterGate(
                            startGate,
                            abortBeforeStart,
                            remainingDirections,
                            closePair,
                            releaseSlot,
                        ) {
                            pump(client, upstream, context, remainingDirections, closePair, releaseSlot, clientByteLimit)
                        }
                    }
                    submitted += 1
                    tunnelWorkers.execute {
                        // A plain-HTTP exchange is over when the origin closes; free the client and slot.
                        runPumpAfterGate(
                            startGate,
                            abortBeforeStart,
                            remainingDirections,
                            closePair,
                            releaseSlot,
                        ) {
                            pump(
                                upstream,
                                client,
                                context,
                                remainingDirections,
                                closePair,
                                releaseSlot,
                                closePairOnEnd = clientByteLimit != null,
                            )
                        }
                    }
                    submitted += 1
                    true
                } catch (_: RejectedExecutionException) {
                    // Release any already-submitted CONNECT pump from its closed gate;
                    // it observes abortBeforeStart and accounts for its own direction.
                    abortBeforeStart?.set(true)
                    startGate?.countDown()
                    // Each direction owns one decrement. If submission fails, account for
                    // every direction that will never run so the slot cannot leak forever.
                    repeat(TUNNEL_DIRECTION_COUNT - submitted) {
                        if (remainingDirections.decrementAndGet() == 0) releaseSlot()
                    }
                    closePair()
                    false
                }
            }
        }
        return pumpsSubmitted
    }

    private fun runPumpAfterGate(
        startGate: CountDownLatch?,
        abortBeforeStart: AtomicBoolean?,
        remainingDirections: AtomicInteger,
        closePair: () -> Unit,
        releaseSlot: () -> Unit,
        action: () -> Unit,
    ) {
        if (startGate == null) {
            action()
            return
        }
        try {
            startGate.await()
            if (abortBeforeStart?.get() == true) {
                closePair()
                if (remainingDirections.decrementAndGet() == 0) {
                    closePair()
                    releaseSlot()
                }
            } else {
                action()
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            closePair()
            if (remainingDirections.decrementAndGet() == 0) {
                closePair()
                releaseSlot()
            }
        }
    }

    private fun pump(
        source: Socket,
        destination: Socket,
        context: SiteContext,
        remainingDirections: AtomicInteger,
        closePair: () -> Unit,
        releaseSlot: () -> Unit,
        byteLimit: Long? = null,
        closePairOnEnd: Boolean = false,
    ) {
        try {
            var remaining = byteLimit
            val input = source.getInputStream()
            val output = destination.getOutputStream()
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            while (true) {
                if (!isCurrent(context)) {
                    closePair()
                    break
                }
                // Past the declared body, never forward additional client bytes.
                // Keep the Tor stream write side open while waiting for the response.
                val draining = remaining == 0L
                val readLimit = if (draining) buffer.size else
                    remaining?.let { minOf(buffer.size.toLong(), it).toInt() } ?: buffer.size
                val count = try {
                    input.read(buffer, 0, readLimit)
                } catch (_: SocketTimeoutException) {
                    if (!isCurrent(context)) {
                        closePair()
                        break
                    }
                    continue
                }
                if (!isCurrent(context)) {
                    closePair()
                    break
                }
                if (count < 0) break
                if (draining) break
                if (remaining != null) remaining -= count
                // Java sockets have no portable SO_SNDTIMEO. A shared watchdog closes
                // both endpoints if a peer stops reading and a pump blocks in write.
                val writeDeadline = writeTimeoutScheduler.schedule(closePair, writeTimeoutMs, TimeUnit.MILLISECONDS)
                try {
                    output.write(buffer, 0, count)
                    output.flush()
                } finally {
                    writeDeadline.cancel(false)
                }
            }
            runCatching { destination.shutdownOutput() }
            if (closePairOnEnd) closePair()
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
        NovaCore.guestTorIsolationUsername(context.site, context.nonce)?.let { return it }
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
        running && NovaCore.guestTorGenerationMatches(generation, context.generation) && identityNonce == context.nonce

    private fun advanceGenerationLocked(): Boolean {
        val next = NovaCore.nextGuestTorGeneration(generation) ?: return false
        generation = next
        return true
    }

    private fun isRunningAndReady(): Boolean = NovaCore.guestTorRelayAdmit(
        guest = true, verified = safeTorReady(), bound = true, running = running && !closed,
        port = torPort, hasSiteOrPending = true,
    )

    private fun safeTorReady(): Boolean = runCatching(isTorReady).getOrDefault(false)

    @Suppress("ThrowsCount")
    private fun readSocksMessage(input: java.io.InputStream): SocksMessage {
        val header = readExact(input, 4)
        val version = header[0].toInt() and 0xff
        val replyCode = header[1].toInt() and 0xff
        val reserved = header[2].toInt() and 0xff
        if (version != SOCKS_VERSION || reserved != 0 || replyCode !in SOCKS_REPLY_MIN..SOCKS_REPLY_MAX) {
            throw IllegalStateException("Invalid SOCKS5 reply header.")
        }
        val address = when (header[3].toInt() and 0xff) {
            IPV4_ADDRESS -> readExact(input, IPV4_ADDRESS_BYTES)
            DOMAIN_ADDRESS -> {
                val length = readExact(input, 1)
                val size = length[0].toInt() and 0xff
                if (size !in 1..MAX_SOCKS_CREDENTIAL_BYTES) {
                    throw IllegalStateException("Invalid SOCKS5 bound domain length.")
                }
                val domain = readExact(input, size)
                if (domain.any { (it.toInt() and 0xff) !in SOCKS_DOMAIN_ASCII_MIN..SOCKS_DOMAIN_ASCII_MAX }) {
                    throw IllegalStateException("Invalid SOCKS5 bound domain address.")
                }
                byteArrayOf(length[0]) + domain
            }
            IPV6_ADDRESS -> readExact(input, IPV6_ADDRESS_BYTES)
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

    /** ConcurrentHashMap-backed set snapshots must use toArray, not size-then-iterate. */
    private fun snapshotSockets(): List<Socket> = ArrayList(sockets)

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
            pendingSiteNavigation = null
            generation = NovaCore.nextGuestTorGeneration(generation) ?: Long.MAX_VALUE
            staleSockets = snapshotSockets()
            sockets.clear()
            tunnelWorkers.queue.clear()
            clientUsername?.fill(0)
            clientPassword?.fill(0)
            clientUsername = null
            clientPassword = null
            readinessWatchdog?.cancel(false)
            readinessWatchdog = null
            server = listener
            listener = null
            localPort = 0
        }
        runCatching { server?.close() }
        staleSockets.forEach { runCatching { it.close() } }
        // Release reservations held by queued pump tasks that shutdownNow() will not run.
        // Use ConcurrentHashMap-backed toArray snapshot semantics. Kotlin toList()
        // can size-then-iterate this weakly consistent set and throw if pumps
        // concurrently remove their release callbacks during shutdown.
        ArrayList(activeTunnelReleases).forEach { runCatching { it.run() } }
        handshakeWorkers.shutdownNow()
        tunnelWorkers.shutdownNow()
        writeTimeoutScheduler.shutdownNow()
        rsaAuthenticator.close()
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
        const val SOCKS_METHOD_SELECTION_BYTES = 2
        const val SINGLE_AUTH_METHOD_COUNT = 1
        const val MAX_SOCKS_CREDENTIAL_BYTES = 255
        const val SOCKS_AUTH_SUCCESS = 0
        const val TUNNEL_DIRECTION_COUNT = 2
        const val TUNNEL_READINESS_POLL_MS = 1_000
        const val READINESS_CHECK_MS = 250L
        const val RFC1929_VERSION = 1
        const val USERNAME_PASSWORD_METHOD = 2
        const val CONNECT_COMMAND = 1
        const val SUCCEEDED_REPLY = 0
        const val SOCKS_REPLY_MIN = 0
        const val SOCKS_REPLY_MAX = 8
        const val SOCKS_DOMAIN_ASCII_MIN = 0x21
        const val SOCKS_DOMAIN_ASCII_MAX = 0x7e
        const val IPV4_ADDRESS = 1
        const val DOMAIN_ADDRESS = 3
        const val IPV6_ADDRESS = 4
        const val ACCEPT_BACKLOG = 32
        const val MAX_HTTP_HEADER_BYTES = 16 * 1024
        const val MAX_HTTP_HEADER_COUNT = 100
        const val MAX_PROXY_AUTHORIZATION_CHARS = 512
        const val MAX_PROXY_HOST_CHARS = 253
        val CONTENT_LENGTH = Regex("[0-9]{1,19}")
        val PROXY_PORT = Regex("[0-9]{1,5}")
        val HOP_BY_HOP_HEADERS = setOf("connection", "keep-alive", "te", "trailer", "transfer-encoding", "upgrade", "proxy-connection")
        const val HTTP_DEFAULT_PORT = 80
        const val CR = 13
        const val LF = 10
        const val COLON = 58
        const val IPV4_PART_COUNT = 4
        const val IPV4_MIN_VALUE = 0
        const val IPV4_MAX_VALUE = 255
        const val IPV4_ADDRESS_BYTES = 4
        const val IPV6_ADDRESS_BYTES = 16
        val VISIBLE_ASCII = '!'..'~'
        val FRAMING_HEADERS = setOf("content-length", "transfer-encoding", "host")
        val HTTP_TOKEN = Regex("[!#$%&'*+.^_|~0-9A-Za-z-]+")
        // Conservative bounded pools for low-memory Android devices (~4 GB RAM).
        const val HANDSHAKE_CORE_THREADS = 2
        const val MAX_HANDSHAKE_THREADS = 4
        const val MAX_QUEUED_HANDSHAKES = 16
        const val MAX_HANDSHAKE_ADMISSIONS = MAX_HANDSHAKE_THREADS + MAX_QUEUED_HANDSHAKES
        const val MAX_UNAUTHENTICATED_ADMISSIONS = 8
        const val MAX_ACTIVE_TUNNELS = 12
        const val MAX_TUNNEL_WORKER_THREADS = MAX_ACTIVE_TUNNELS * TUNNEL_DIRECTION_COUNT
        const val MAX_QUEUED_TUNNEL_PUMPS = MAX_ACTIVE_TUNNELS * TUNNEL_DIRECTION_COUNT
        const val HANDSHAKE_TIMEOUT_MS = 5_000
        const val HEADER_DEADLINE_MS = 3_000L
        const val UPSTREAM_CONNECT_TIMEOUT_MS = 5_000
        const val WRITE_TIMEOUT_MS = 10_000L
        const val MAX_HTTP_REQUEST_BODY_BYTES = 32L * 1024L * 1024L
        const val COPY_BUFFER_BYTES = 16 * 1024
        val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val SECURE_RANDOM = SecureRandom()
    }
}

/**
 * Shared, non-resolving destination policy for HTTP absolute-form, CONNECT and
 * the final SOCKS5 encoder. Hostnames remain names and are resolved by Tor;
 * numeric literals are canonicalized and checked before they can reach SOCKS.
 */
internal object GuestTorDestinationPolicy {
    private const val MAX_HOST_CHARS = 253
    private const val MAX_LABEL_CHARS = 63
    private const val IPV4_PARTS = 4
    private const val IPV6_BYTES = 16
    private val numericFinalLabel = Regex("[0-9]+|0x[0-9a-f]*")
    private val ipv6Characters = Regex("[0-9A-Fa-f:.]+")

    fun canonicalize(rawHost: String): String? {
        if (rawHost.isEmpty() || rawHost.length > MAX_HOST_CHARS) return null
        val withoutRootDot = rawHost.removePrefix("[").removeSuffix("]").removeSuffix(".")
        val ascii = if (withoutRootDot.contains(':')) withoutRootDot.lowercase(Locale.ROOT) else runCatching {
            IDN.toASCII(withoutRootDot, IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT)
        }.getOrNull() ?: return null
        if (NovaCore.isNativeAvailable()) return NovaCore.canonicalGuestTorDestination(ascii)
        return canonicalizeFallback(rawHost)
    }

    private fun canonicalizeFallback(rawHost: String): String? {
        if (rawHost.isEmpty() || rawHost.length > MAX_HOST_CHARS ||
            rawHost.any { it !in '!'..'~' || it == '%' || it == '/' || it == '@' || it == '\\' }
        ) return null

        if (rawHost.contains(':')) {
            if (!ipv6Characters.matches(rawHost)) return null
            val parsed = runCatching { InetAddress.getByName(rawHost) }.getOrNull() ?: return null
            val bytes = parsed.address
            // Some JDK/Android implementations normalize ::ffff:a.b.c.d to
            // Inet4Address. Treat both representations identically.
            if (bytes.size == IPV4_PARTS) return canonicalizeIpv4(bytes)
            if (bytes.size != IPV6_BYTES) return null
            if (isIpv4Embedded(bytes)) return canonicalizeIpv4(bytes.copyOfRange(12, 16))
            if (isBlockedIpv6(bytes)) return null
            return runCatching {
                InetAddress.getByAddress(bytes).hostAddress.substringBefore('%').lowercase(Locale.ROOT)
            }.getOrNull()
        }

        if (rawHost.all { it.isDigit() || it == '.' }) {
            val parts = rawHost.split('.')
            if (parts.size != IPV4_PARTS || parts.any { part ->
                    part.isEmpty() || part.length > 3 || (part.length > 1 && part.startsWith('0')) ||
                        !part.all(Char::isDigit) || part.toIntOrNull()?.let { it in 0..255 } != true
                }
            ) return null
            val bytes = parts.map { it.toInt().toByte() }.toByteArray()
            return canonicalizeIpv4(bytes)
        }

        val withoutRootDot = rawHost.removeSuffix(".")
        val ascii = runCatching {
            IDN.toASCII(withoutRootDot, IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT)
        }.getOrNull() ?: return null
        if (ascii.isEmpty() || ascii.length > MAX_HOST_CHARS ||
            ascii.split('.').any { label ->
                label.isEmpty() || label.length > MAX_LABEL_CHARS || label.startsWith('-') || label.endsWith('-')
            }
        ) return null
        if (ascii == "localhost" || ascii.endsWith(".localhost") || ascii == "localdomain" ||
            ascii.endsWith(".localdomain") || ascii == "local" || ascii.endsWith(".local")
        ) return null
        val labels = ascii.split('.')
        if (numericFinalLabel.matches(labels.last())) return null
        if (labels.any { it.startsWith("xn--") && IDN.toUnicode(it) == it }) return null
        return ascii
    }

    private fun canonicalizeIpv4(bytes: ByteArray): String? {
        if (bytes.size != IPV4_PARTS) return null
        val octets = bytes.map { it.toInt() and 0xff }
        val first = octets[0]
        val second = octets[1]
        val blocked = first == 0 || first == 10 || first == 127 ||
            (first == 169 && second == 254) ||
            (first == 172 && second in 16..31) ||
            (first == 192 && second == 168) ||
            (first == 100 && second in 64..127) ||
            first in 224..239 || octets.all { it == 255 }
        if (blocked) return null
        return octets.joinToString(".")
    }

    private fun isIpv4Embedded(bytes: ByteArray): Boolean {
        val mapped = (0 until 10).all { bytes[it] == 0.toByte() } &&
            bytes[10] == 0xff.toByte() && bytes[11] == 0xff.toByte()
        val compatible = (0 until 12).all { bytes[it] == 0.toByte() }
        return mapped || compatible
    }

    private fun isBlockedIpv6(bytes: ByteArray): Boolean {
        val first = bytes[0].toInt() and 0xff
        val second = bytes[1].toInt() and 0xff
        val unspecified = bytes.all { it == 0.toByte() }
        val loopback = (0 until 15).all { bytes[it] == 0.toByte() } && bytes[15] == 1.toByte()
        val uniqueLocal = (first and 0xfe) == 0xfc
        val linkLocal = first == 0xfe && (second and 0xc0) == 0x80
        val siteLocal = first == 0xfe && (second and 0xc0) == 0xc0
        val multicast = first == 0xff
        return unspecified || loopback || uniqueLocal || linkLocal || siteLocal || multicast
    }
}

internal data class GuestTorProxyCredentials(val username: String, val password: String) {
    /** The generated data-class form would put both secrets into any log or diagnostic. */
    override fun toString(): String = "GuestTorProxyCredentials(redacted)"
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
        return fromHost(parsed.host)
    }

    /** Derive isolation from the actual proxy destination, never the pending tab URL. */
    fun fromHost(rawHost: String): String? {
        val host = rawHost.removePrefix("[").removeSuffix("]").trimEnd('.').lowercase(Locale.ROOT)
        if (host.isEmpty()) return null
        val asciiHost = if (host.contains(':')) host else runCatching { IDN.toASCII(host) }.getOrNull() ?: return null
        if (asciiHost.isEmpty()) return null
        val site = when {
            asciiHost.contains(':') -> asciiHost
            isIpv4Literal(asciiHost) -> asciiHost
            asciiHost == "onion" || asciiHost.endsWith(".onion") -> asciiHost
            else -> runCatching {
                val domain = InternetDomainName.from(asciiHost)
                if (domain.isUnderPublicSuffix) domain.topPrivateDomain().toString() else asciiHost
            }.getOrDefault(asciiHost)
        }
        return NovaCore.canonicalGuestTorSite(site)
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
