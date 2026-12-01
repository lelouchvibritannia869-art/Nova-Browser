package com.nova.browser.engine

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.WebExtension
import java.util.UUID

/**
 * One native-message bridge per GeckoRuntime. Page text is requested on demand and is never
 * persisted by this bridge; Private/Guest sessions are supported by the built-in extension.
 */
object GeckoPageReaderBridge {
    private const val EXTENSION_ID = "nova-page-reader@nova.browser"
    private const val NATIVE_APP = "nova_page_reader"
    private const val EXTENSION_URI = "resource://android/assets/nova_page_reader/"
    private const val REQUEST_TIMEOUT_MS = 6_000L
    private val handler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var installedRuntime: GeckoRuntime? = null
    private var installing = false
    private var nativePort: WebExtension.Port? = null
    private val pending = linkedMapOf<String, PendingRequest>()

    private data class PendingRequest(
        val ownerId: String,
        val expectedUrl: String,
        val isStillCurrent: () -> Boolean,
        val callback: (String?) -> Unit,
        val timeout: Runnable,
        var sentPort: WebExtension.Port? = null
    )

    private val portDelegate = object : WebExtension.PortDelegate {
        override fun onPortMessage(message: Any, port: WebExtension.Port) {
            val payload = message as? JSONObject ?: return
            if (payload.optString("type") != "page_text") return
            val requestId = payload.optString("requestId")
            val request = synchronized(lock) { pending[requestId] } ?: return
            if (!runCatching(request.isStillCurrent).getOrDefault(false)) {
                complete(requestId, null)
                return
            }
            if (payload.optString("url") != request.expectedUrl || payload.optInt("tabId", -1) < 0) return
            val title = payload.optString("title").trim()
            val text = payload.optString("text").trim()
            val result = listOf(title, text).filter { it.isNotBlank() }.joinToString("\n\n").take(16_000)
            complete(requestId, result.takeIf { it.isNotBlank() })
        }

        override fun onDisconnect(port: WebExtension.Port) {
            synchronized(lock) {
                if (nativePort === port) {
                    nativePort = null
                    pending.values.forEach { if (it.sentPort === port) it.sentPort = null }
                }
            }
        }
    }

    private val messageDelegate = object : WebExtension.MessageDelegate {
        override fun onConnect(port: WebExtension.Port) {
            port.setDelegate(portDelegate)
            synchronized(lock) { nativePort = port }
            // Acknowledge the native-host connection so the extension can reset
            // its bounded reconnect budget only after real communication succeeds.
            runCatching { port.postMessage(JSONObject().put("type", "ready")) }
            sendPendingRequests()
        }
    }

    fun request(runtime: GeckoRuntime, url: String, ownerId: String, isStillCurrent: () -> Boolean, callback: (String?) -> Unit) {
        if (url.isBlank() || !(url.startsWith("https://") || url.startsWith("http://"))) {
            callback(null)
            return
        }
        val requestId = UUID.randomUUID().toString()
        val timeout = Runnable { complete(requestId, null) }
        synchronized(lock) {
            pending[requestId] = PendingRequest(ownerId, url, isStillCurrent, callback, timeout)
        }
        handler.postDelayed(timeout, REQUEST_TIMEOUT_MS)
        ensureInstalled(runtime)
        sendPendingRequests()
    }

    fun cancelRequestsForOwner(ownerId: String) {
        val ids = synchronized(lock) { pending.filterValues { it.ownerId == ownerId }.keys.toList() }
        ids.forEach { complete(it, null) }
    }

    fun ensureInstalled(runtime: GeckoRuntime) {
        synchronized(lock) {
            if (installedRuntime === runtime || installing) return
            installing = true
        }
        runtime.webExtensionController.ensureBuiltIn(EXTENSION_URI, EXTENSION_ID).accept({ extension ->
            if (extension == null) {
                synchronized(lock) { installing = false }
                failPendingRequests()
            } else {
                extension.setMessageDelegate(messageDelegate, NATIVE_APP)
                runtime.webExtensionController.setAllowedInPrivateBrowsing(extension, true).accept({
                    synchronized(lock) { installedRuntime = runtime; installing = false }
                    sendPendingRequests()
                }, {
                    // The extension remains usable in normal tabs if the platform refuses private access.
                    synchronized(lock) { installedRuntime = runtime; installing = false }
                    sendPendingRequests()
                })
            }
        }, {
            synchronized(lock) { installing = false }
            failPendingRequests()
        })
    }

    private fun sendPendingRequests() {
        val snapshot = synchronized(lock) {
            val port = nativePort ?: return
            port to pending.filterValues { it.sentPort !== port }.map { it.key to it.value.expectedUrl }
        }
        snapshot.second.forEach { (id, url) ->
            val current = synchronized(lock) { pending[id]?.isStillCurrent }
            if (current == null || !runCatching(current).getOrDefault(false)) {
                complete(id, null)
                return@forEach
            }
            val shouldSend = synchronized(lock) {
                pending[id]?.takeIf { nativePort === snapshot.first && it.sentPort !== snapshot.first }
                    ?.also { it.sentPort = snapshot.first } != null
            }
            if (shouldSend) runCatching {
                snapshot.first.postMessage(JSONObject().put("type", "extract").put("requestId", id).put("url", url))
            }.onFailure {
                synchronized(lock) { pending[id]?.sentPort = null }
            }
        }
    }

    private fun complete(id: String, result: String?) {
        val request = synchronized(lock) { pending.remove(id) } ?: return
        handler.removeCallbacks(request.timeout)
        handler.post { request.callback(result) }
    }

    private fun failPendingRequests() {
        val ids = synchronized(lock) { pending.keys.toList() }
        ids.forEach { complete(it, null) }
    }
}
