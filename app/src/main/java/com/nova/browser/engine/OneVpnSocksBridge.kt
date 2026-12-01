package com.nova.browser.engine

import android.util.Base64
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Presents a loopback SOCKS5 endpoint to GeckoView and tunnels each CONNECT
 * through the official authenticated 1VPN HTTPS proxy. Destination DNS stays
 * at the proxy because Gecko sends domain names in SOCKS requests.
 */
internal class OneVpnSocksBridge : Closeable {
    @Volatile private var proxyHost: String = OneVpnProxyProvider.initialHost()
    @Volatile private var closed = false
    @Volatile var onFailure: (() -> Unit)? = null
    private val server = ServerSocket()
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()
    private val workers = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "nova-1vpn-socks-worker").apply { isDaemon = true }
    }
    private var acceptThread: Thread? = null

    fun start(): Int {
        check(!server.isBound) { "1VPN bridge is already started" }
        server.reuseAddress = true
        server.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 32)
        acceptThread = Thread({
            while (!closed) {
                try {
                    val client = server.accept()
                    activeSockets += client
                    workers.execute { handleClient(client) }
                } catch (error: Exception) {
                    if (!closed) onFailure?.invoke()
                }
            }
        }, "nova-1vpn-socks-accept").apply { isDaemon = true; start() }
        OneVpnProxyProvider.refreshHosts { host -> proxyHost = host }
        return server.localPort
    }

    private fun handleClient(client: Socket) {
        var upstream: Socket? = null
        try {
            client.tcpNoDelay = true
            client.soTimeout = 15_000
            val input = DataInputStream(client.getInputStream())
            val output = DataOutputStream(BufferedOutputStream(client.getOutputStream()))
            if (input.readUnsignedByte() != 5) throw IllegalStateException("Unsupported SOCKS version")
            val methodCount = input.readUnsignedByte()
            val methods = ByteArray(methodCount)
            input.readFully(methods)
            if (methods.none { it.toInt() == 0 }) {
                output.write(byteArrayOf(5, 0xff.toByte())); output.flush(); return
            }
            output.write(byteArrayOf(5, 0)); output.flush()

            if (input.readUnsignedByte() != 5) throw IllegalStateException("Invalid SOCKS request")
            val command = input.readUnsignedByte()
            input.readUnsignedByte() // reserved
            val addressType = input.readUnsignedByte()
            val destination = when (addressType) {
                1 -> ByteArray(4).also { input.readFully(it) }.let { InetAddress.getByAddress(it).hostAddress }
                3 -> ByteArray(input.readUnsignedByte()).also { input.readFully(it) }.toString(Charsets.UTF_8)
                4 -> ByteArray(16).also { input.readFully(it) }.let { InetAddress.getByAddress(it).hostAddress }
                else -> throw IllegalArgumentException("Unsupported SOCKS address type")
            }
            val destinationPort = input.readUnsignedShort()
            if (command != 1 || destination.isBlank() || destinationPort !in 1..65535) {
                writeSocksReply(output, if (command == 1) 8 else 7)
                return
            }

            upstream = openAuthenticatedTunnel(destination, destinationPort)
            client.soTimeout = 0
            upstream.soTimeout = 0
            output.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0)); output.flush()
            relay(client, upstream)
        } catch (error: Exception) {
            runCatching {
                val out = DataOutputStream(client.getOutputStream())
                writeSocksReply(out, 1)
            }
            if (!closed) onFailure?.invoke()
        } finally {
            runCatching { upstream?.close() }
            runCatching { client.close() }
            activeSockets.remove(client)
            upstream?.let(activeSockets::remove)
        }
    }

    private fun openAuthenticatedTunnel(destination: String, port: Int): Socket {
        val host = proxyHost
        check(OneVpnProxyProvider.isKnownHost(host)) { "Untrusted 1VPN proxy host" }
        val raw = Socket()
        val tls = try {
            raw.connect(InetSocketAddress(host, 443), 10_000)
            raw.soTimeout = 15_000
            (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(raw, host, 443, true) as SSLSocket
        } catch (error: Exception) {
            runCatching { raw.close() }
            throw error
        }
        try {
            tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            tls.startHandshake()
        } catch (error: Exception) {
            runCatching { tls.close() }
            throw error
        }
        tls.tcpNoDelay = true
        try {
            val authority = if (destination.contains(':')) "[$destination]:$port" else "$destination:$port"
            val credentials = Base64.encodeToString(
                "${OneVpnProxyProvider.USERNAME}:${OneVpnProxyProvider.PASSWORD}".toByteArray(Charsets.UTF_8),
                Base64.NO_WRAP
            )
            val request = "CONNECT $authority HTTP/1.1\r\n" +
                "Host: $authority\r\n" +
                "Proxy-Authorization: Basic $credentials\r\n" +
                "Proxy-Connection: Keep-Alive\r\n\r\n"
            tls.getOutputStream().write(request.toByteArray(Charsets.US_ASCII))
            tls.getOutputStream().flush()
            val header = readHttpHeader(tls)
            val status = String(header, Charsets.US_ASCII).lineSequence().firstOrNull().orEmpty()
            if (!(status.startsWith("HTTP/1.1 200 ") || status.startsWith("HTTP/1.0 200 "))) {
                throw IllegalStateException("1VPN CONNECT was rejected")
            }
            activeSockets += tls
            return tls
        } catch (error: Exception) {
            runCatching { tls.close() }
            throw error
        }
    }

    /** Read only through CRLFCRLF so no tunneled application bytes are consumed. */
    private fun readHttpHeader(socket: Socket): ByteArray {
        val result = ByteArrayOutputStream()
        val input = socket.getInputStream()
        var matched = 0
        while (result.size() < 16 * 1024) {
            val value = input.read()
            if (value < 0) throw IllegalStateException("1VPN closed before CONNECT completed")
            result.write(value)
            matched = when {
                matched == 0 && value == 13 -> 1
                matched == 1 && value == 10 -> 2
                matched == 2 && value == 13 -> 3
                matched == 3 && value == 10 -> 4
                value == 13 -> 1
                else -> 0
            }
            if (matched == 4) return result.toByteArray()
        }
        throw IllegalStateException("1VPN returned an oversized CONNECT response")
    }

    private fun relay(client: Socket, upstream: Socket) {
        val clientToProxy = Thread({ copyStream(client, upstream) }, "nova-1vpn-client-upstream").apply { isDaemon = true }
        val proxyToClient = Thread({ copyStream(upstream, client) }, "nova-1vpn-upstream-client").apply { isDaemon = true }
        clientToProxy.start(); proxyToClient.start()
        clientToProxy.join(); proxyToClient.join()
    }

    private fun copyStream(source: Socket, destination: Socket) {
        try {
            val input = source.getInputStream()
            val output = destination.getOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (!closed) {
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
                output.flush()
            }
            runCatching { destination.shutdownOutput() }
        } catch (_: Exception) {
            // Socket closure is the normal signal used to end a CONNECT tunnel.
        }
    }

    private fun writeSocksReply(output: DataOutputStream, code: Int) {
        runCatching {
            output.write(byteArrayOf(5, code.toByte(), 0, 1, 0, 0, 0, 0, 0, 0))
            output.flush()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { server.close() }
        activeSockets.toList().forEach { runCatching { it.close() } }
        activeSockets.clear()
        workers.shutdownNow()
    }
}
