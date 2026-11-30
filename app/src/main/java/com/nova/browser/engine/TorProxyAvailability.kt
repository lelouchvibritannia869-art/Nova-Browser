package com.nova.browser.engine

import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executor

/** Orbot exposes a local SOCKS5 listener when its Tor connection is ready. */
object TorProxyAvailability {
    const val ORBOT_PACKAGE = "org.torproject.android"
    const val SOCKS_HOST = "127.0.0.1"
    const val SOCKS_PORT = 9050

    fun checkAsync(
        worker: Executor,
        callbackExecutor: Executor,
        probe: () -> Boolean = { isReady() },
        callback: (Boolean) -> Unit
    ) {
        worker.execute {
            val ready = runCatching(probe).getOrDefault(false)
            callbackExecutor.execute { callback(ready) }
        }
    }

    fun isReady(timeoutMs: Int = 400): Boolean = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(SOCKS_HOST, SOCKS_PORT), timeoutMs)
            socket.soTimeout = timeoutMs
            socket.getOutputStream().apply {
                write(byteArrayOf(0x05, 0x01, 0x00))
                flush()
            }
            val input = socket.getInputStream()
            input.read() == 0x05 && input.read() == 0x00
        }
    }.getOrDefault(false)
}
