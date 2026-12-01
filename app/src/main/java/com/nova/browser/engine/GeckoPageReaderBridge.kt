package com.nova.browser.engine

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import java.util.IdentityHashMap
import java.util.UUID

/**
 * GeckoView 149 has no session-scoped native-message delegate. To prevent same-URL
 * cross-session disclosure, this bridge only reads a page while exactly one GeckoSession
 * is registered. Requests fail closed whenever more than one session is alive.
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
    private val registeredSessions = IdentityHashMap<GeckoSession, String>()

    private data class PendingRequest(
        val ownerId: String,
        val expectedSession: GeckoSession,
        val expectedUrl: String,
        val isStillCurrent: () -> Boolean,
        val callback: (String?) -> Unit,
        val timeout: Runnable,
        var sentPort: WebExtension.Port? = null
    )

    fun registerSession(session: GeckoSession, ownerId: String) {
        val hasMultipleSessions = synchronized(lock) {
            registeredSessions[session] = ownerId
            registeredSessions.size > 1
        }
        if (hasMultipleSessions) failPendingRequests()
    }

    fun unregisterSession(session: GeckoSession) {
        synchronized(lock) { registeredSessions.remove(session) }
    }

    private fun isExclusiveSession(session: GeckoSession): Boolean = synchronized(lock) {
        GeckoPageReaderSessionPolicy.canRead(session, registeredSessions.keys)
    }

    private val portDelegate = object : WebExtension.PortDelegate {
        override fun onPortMessage(message: Any, port: WebExtension.Port) {
            val payload = message as? JSONObject ?: return
            val requestId = payload.optString("requestId")
            val request = synchronized(lock) { pending[requestId] } ?: return
            when (payload.optString("type")) {
                "unavailable" -> complete(requestId, null)
                "page_text" -> {
                    if (!isExclusiveSession(request.expectedSession)) {
                        complete(requestId, null)
                        return
                    }
                    if (payload.optString("url") != request.expectedUrl || payload.optInt("tabId", -1) < 0) return
                    if (!runCatching(request.isStillCurrent).getOrDefault(false)) {
                        complete(requestId, null)
                        return
                    }
                    val title = payload.optString("title").trim()
                    val text = payload.optString("text").trim()
                    val result = listOf(title, text).filter { it.isNotBlank() }.joinToString("\n\n").take(16_000)
                    complete(requestId, result.takeIf { it.isNotBlank() })
                }
            }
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
            runCatching { port.postMessage(JSONObject().put("type", "ready")) }
            sendPendingRequests()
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
        if (url.isBlank() || !(url.startsWith("https://") || url.startsWith("http://")) || !isExclusiveSession(session)) {
            callback(null)
            return
        }
        val requestId = UUID.randomUUID().toString()
        val timeout = Runnable { complete(requestId, null) }
        synchronized(lock) {
            if (!GeckoPageReaderSessionPolicy.canRead(session, registeredSessions.keys)) {
                callback(null)
                return
            }
            pending[requestId] = PendingRequest(ownerId, session, url, isStillCurrent, callback, timeout)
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
                return@accept
            }
            extension.setMessageDelegate(messageDelegate, NATIVE_APP)
            val finishInstall = {
                synchronized(lock) {
                    installedRuntime = runtime
                    installedExtension = extension
                    installing = false
                }
                sendPendingRequests()
            }
            runCatching {
                runtime.webExtensionController.setAllowedInPrivateBrowsing(extension, true).accept(
                    { finishInstall() },
                    { finishInstall() }
                )
            }.onFailure { finishInstall() }
        }, {
            synchronized(lock) { installing = false }
            failPendingRequests()
        })
    }

    private fun sendPendingRequests() {
        val snapshot = synchronized(lock) {
            val port = nativePort ?: return
            port to pending.map { (id, request) -> Triple(id, request.expectedUrl, request.expectedSession) }
                .filter { (id, _, _) -> pending[id]?.sentPort !== port }
        }
        snapshot.second.forEach { (id, url, session) ->
            if (!isExclusiveSession(session)) {
                complete(id, null)
                return@forEach
            }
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
        handler.post {
            val stillCurrent = runCatching(request.isStillCurrent).getOrDefault(false) &&
                isExclusiveSession(request.expectedSession)
            request.callback(if (stillCurrent) result else null)
        }
    }

    private fun failPendingRequests() {
        val ids = synchronized(lock) { pending.keys.toList() }
        ids.forEach { complete(it, null) }
    }
}
