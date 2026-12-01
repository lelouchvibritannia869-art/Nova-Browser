package com.nova.browser.engine

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import java.util.UUID

/**
 * One native-message bridge per GeckoRuntime. Every page-text response is delivered by a
 * session-scoped WebExtension delegate and checked against the exact requesting GeckoSession.
 */
object GeckoPageReaderBridge {
    private const val EXTENSION_ID = "nova-page-reader@nova.browser"
    private const val NATIVE_APP = "nova_page_reader"
    private const val EXTENSION_URI = "resource://android/assets/nova_page_reader/"
    private const val REQUEST_TIMEOUT_MS = 6_000L
    private val handler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var installedRuntime: GeckoRuntime? = null
    private var installedExtension: WebExtension? = null
    private var installing = false
    private var nativePort: WebExtension.Port? = null
    private val pending = linkedMapOf<String, PendingRequest>()

    private data class PendingRequest(
        val ownerId: String,
        val expectedSession: GeckoSession,
        val expectedUrl: String,
        val isStillCurrent: () -> Boolean,
        val callback: (String?) -> Unit,
        val timeout: Runnable,
        var sentPort: WebExtension.Port? = null
    )

    private val portDelegate = object : WebExtension.PortDelegate {
        override fun onPortMessage(message: Any, port: WebExtension.Port) {
            val payload = message as? JSONObject ?: return
            if (payload.optString("type") != "unavailable") return
            complete(payload.optString("requestId"), null)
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
            // Reset the extension reconnect budget only after a real native connection exists.
            runCatching { port.postMessage(JSONObject().put("type", "ready")) }
            sendPendingRequests()
        }

        override fun onMessage(
            nativeApp: String,
            message: Any,
            sender: WebExtension.MessageSender
        ): GeckoResult<Any>? {
            if (nativeApp != NATIVE_APP) return null
            val payload = message as? JSONObject ?: return null
            if (payload.optString("type") != "page_text") return null
            val requestId = payload.optString("requestId")
            val request = synchronized(lock) { pending[requestId] } ?: return null
            // GeckoView supplies the originating GeckoSession for content-script messages.
            // Never accept text from another session, even when both sessions show the same URL.
            if (sender.session !== request.expectedSession) return null
            if (payload.optString("url") != request.expectedUrl || payload.optInt("tabId", -1) < 0) return null
            if (!runCatching(request.isStillCurrent).getOrDefault(false)) {
                complete(requestId, null)
                return null
            }
            val title = payload.optString("title").trim()
            val text = payload.optString("text").trim()
            val result = listOf(title, text).filter { it.isNotBlank() }.joinToString("\n\n").take(16_000)
            complete(requestId, result.takeIf { it.isNotBlank() })
            return null
        }
    }

    fun request(
        runtime: GeckoRuntime,
        session: GeckoSession,
        url: String,
        ownerId: String,
        isStillCurrent: () -> Boolean,
        callback: (String?) -> Unit
    ) {
        if (url.isBlank() || !(url.startsWith("https://") || url.startsWith("http://"))) {
            callback(null)
            return
        }
        val requestId = UUID.randomUUID().toString()
        val timeout = Runnable { complete(requestId, null) }
        synchronized(lock) {
            pending[requestId] = PendingRequest(ownerId, session, url, isStillCurrent, callback, timeout)
        }
        handler.postDelayed(timeout, REQUEST_TIMEOUT_MS)
        ensureInstalled(runtime)
        bindSession(session)
        sendPendingRequests()
    }

    fun cancelRequestsForOwner(ownerId: String) {
        val ids = synchronized(lock) { pending.filterValues { it.ownerId == ownerId }.keys.toList() }
        ids.forEach { complete(it, null) }
    }

    fun unregisterSession(session: GeckoSession) {
        val extension = synchronized(lock) { installedExtension } ?: return
        runCatching { session.webExtensionController.setMessageDelegate(extension, null, NATIVE_APP) }
    }

    fun ensureInstalled(runtime: GeckoRuntime) {
        synchronized(lock) {
            if (installedRuntime === runtime || installing) return
            installing = true
        }
        val extension = WebExtension(
            EXTENSION_URI,
            EXTENSION_ID,
            WebExtension.Flags.ALLOW_CONTENT_MESSAGING
        )
        runCatching {
            runtime.registerWebExtension(extension).accept({ registered ->
                registered.setMessageDelegate(messageDelegate, NATIVE_APP)
            val finishInstall = {
                synchronized(lock) {
                    installedRuntime = runtime
                    installedExtension = registered
                    installing = false
                }
                bindPendingSessions()
                sendPendingRequests()
            }
            runCatching {
                runtime.webExtensionController.setAllowedInPrivateBrowsing(registered, true).accept(
                    { finishInstall() },
                    { finishInstall() }
                )
            }.onFailure { finishInstall() }
            }, {
                synchronized(lock) { installing = false }
                failPendingRequests()
            })
        }.onFailure {
            synchronized(lock) { installing = false }
            failPendingRequests()
        }
    }

    private fun bindSession(session: GeckoSession) {
        val extension = synchronized(lock) { installedExtension } ?: return
        runCatching { session.webExtensionController.setMessageDelegate(extension, messageDelegate, NATIVE_APP) }
    }

    private fun bindPendingSessions() {
        val extension = synchronized(lock) { installedExtension } ?: return
        val sessions = synchronized(lock) { pending.values.map { it.expectedSession }.distinct() }
        sessions.forEach { session ->
            runCatching { session.webExtensionController.setMessageDelegate(extension, messageDelegate, NATIVE_APP) }
        }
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
