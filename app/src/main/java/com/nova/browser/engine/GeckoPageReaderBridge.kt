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
 * Keeps page-reader native ports bound to the GeckoSession that opened them.
 * Each GeckoSession receives its own WebExtension message delegate and port.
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

    private val portsBySession = IdentityHashMap<GeckoSession, WebExtension.Port>()
    private val sessionsByPort = IdentityHashMap<WebExtension.Port, GeckoSession>()
    private val delegatesBySession = IdentityHashMap<GeckoSession, WebExtension.MessageDelegate>()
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
        val (extension, invalidatedRequests) = synchronized(lock) {
            registeredSessions[session] = ownerId
            val requests = if (registeredSessions.size > 1) pending.toList().also { pending.clear() } else emptyList()
            installedExtension to requests
        }
        // Remove requests atomically with registration so they cannot become valid again
        // if the second session closes before an asynchronous response is delivered.
        invalidatedRequests.forEach { (_, request) ->
            handler.removeCallbacks(request.timeout)
            handler.post { request.callback(null) }
        }
        if (extension != null) attachSessionDelegate(session, extension)
    }

    fun unregisterSession(session: GeckoSession) {
        val ids = synchronized(lock) {
            registeredSessions.remove(session)
            delegatesBySession.remove(session)
            portsBySession.remove(session)?.let { sessionsByPort.remove(it) }
            pending.filterValues { it.expectedSession === session }.keys.toList()
        }
        ids.forEach { complete(it, null) }
    }

    private fun isRegisteredSession(session: GeckoSession): Boolean = synchronized(lock) {
        GeckoPageReaderSessionPolicy.canRead(session, registeredSessions.keys)
    }

    private val portDelegate = object : WebExtension.PortDelegate {
        override fun onPortMessage(message: Any, port: WebExtension.Port) {
            val payload = message as? JSONObject ?: return
            val requestId = payload.optString("requestId")
            if (requestId.isBlank()) return

            val session = synchronized(lock) { sessionsByPort[port] } ?: return
            val request = synchronized(lock) {
                pending[requestId]?.takeIf { it.expectedSession === session }
            } ?: return

            when (payload.optString("type")) {
                "unavailable" -> complete(requestId, null)
                "page_text" -> {
                    if (!isRegisteredSession(session)) {
                        complete(requestId, null)
                        return
                    }
                    if (payload.optString("url") != request.expectedUrl) return
                    if (!runCatching(request.isStillCurrent).getOrDefault(false)) {
                        complete(requestId, null)
                        return
                    }
                    val title = payload.optString("title").trim()
                    val text = payload.optString("text").trim()
                    val result = listOf(title, text)
                        .filter { it.isNotBlank() }
                        .joinToString("\n\n")
                        .take(16_000)
                    complete(requestId, result.takeIf { it.isNotBlank() })
                }
            }
        }

        override fun onDisconnect(port: WebExtension.Port) {
            synchronized(lock) {
                val session = sessionsByPort.remove(port) ?: return
                if (portsBySession[session] === port) portsBySession.remove(session)
                pending.values.forEach { request ->
                    if (request.sentPort === port) request.sentPort = null
                }
            }
        }
    }

    private fun createSessionDelegate(expectedSession: GeckoSession): WebExtension.MessageDelegate =
        object : WebExtension.MessageDelegate {
            override fun onConnect(port: WebExtension.Port) {
                val senderSession = port.sender?.session
                val accepted = synchronized(lock) {
                    GeckoPageReaderSessionPolicy.canBindPort(senderSession, registeredSessions.keys) &&
                        senderSession === expectedSession &&
                        registeredSessions.containsKey(expectedSession)
                }
                if (!accepted) return

                port.setDelegate(portDelegate)
                synchronized(lock) {
                    if (!registeredSessions.containsKey(expectedSession)) return
                    portsBySession.put(expectedSession, port)?.let { old ->
                        sessionsByPort.remove(old)
                    }
                    sessionsByPort[port] = expectedSession
                }
                runCatching { port.postMessage(JSONObject().put("type", "ready")) }
                sendPendingRequests()
            }
        }

    private fun attachSessionDelegate(session: GeckoSession, extension: WebExtension) {
        val delegate = synchronized(lock) {
            if (!registeredSessions.containsKey(session) ||
                installedExtension !== extension ||
                delegatesBySession.containsKey(session)
            ) return
            createSessionDelegate(session).also { delegatesBySession[session] = it }
        }

        runCatching {
            session.webExtensionController.setMessageDelegate(extension, delegate, NATIVE_APP)
        }.onFailure {
            synchronized(lock) {
                if (delegatesBySession[session] === delegate) delegatesBySession.remove(session)
            }
            failPendingRequestsForSession(session)
        }
    }

    private fun attachRegisteredSessions(extension: WebExtension) {
        val sessions = synchronized(lock) { registeredSessions.keys.toList() }
        sessions.forEach { attachSessionDelegate(it, extension) }
    }

    fun request(
        runtime: GeckoRuntime,
        session: GeckoSession,
        url: String,
        ownerId: String,
        isStillCurrent: () -> Boolean,
        callback: (String?) -> Unit
    ) {
        if (url.isBlank() ||
            !(url.startsWith("https://") || url.startsWith("http://"))
        ) {
            callback(null)
            return
        }

        val requestId = UUID.randomUUID().toString()
        val timeout = Runnable { complete(requestId, null) }
        val accepted = synchronized(lock) {
            if (!GeckoPageReaderSessionPolicy.canRead(session, registeredSessions.keys)) {
                false
            } else {
                pending[requestId] = PendingRequest(
                    ownerId, session, url, isStillCurrent, callback, timeout
                )
                true
            }
        }
        if (!accepted) {
            callback(null)
            return
        }

        handler.postDelayed(timeout, REQUEST_TIMEOUT_MS)
        ensureInstalled(runtime)
        sendPendingRequests()
    }

    fun cancelRequestsForOwner(ownerId: String) {
        val ids = synchronized(lock) {
            pending.filterValues { it.ownerId == ownerId }.keys.toList()
        }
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

            val finishInstall = {
                synchronized(lock) {
                    installedRuntime = runtime
                    installedExtension = extension
                    installing = false
                }
                attachRegisteredSessions(extension)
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
            pending.mapNotNull { (id, request) ->
                val port = portsBySession[request.expectedSession] ?: return@mapNotNull null
                if (request.sentPort === port) null else Triple(id, request, port)
            }
        }

        snapshot.forEach { (id, request, port) ->
            if (!isRegisteredSession(request.expectedSession) ||
                !runCatching(request.isStillCurrent).getOrDefault(false)
            ) {
                complete(id, null)
                return@forEach
            }

            val shouldSend = synchronized(lock) {
                val current = pending[id]
                if (current === request &&
                    portsBySession[request.expectedSession] === port &&
                    current.sentPort !== port
                ) {
                    current.sentPort = port
                    true
                } else {
                    false
                }
            }

            if (shouldSend) {
                runCatching {
                    port.postMessage(
                        JSONObject()
                            .put("type", "extract")
                            .put("requestId", id)
                            .put("url", request.expectedUrl)
                    )
                }.onFailure {
                    synchronized(lock) {
                        if (pending[id] === request && request.sentPort === port) {
                            request.sentPort = null
                        }
                    }
                }
            }
        }
    }

    private fun complete(id: String, result: String?) {
        val request = synchronized(lock) { pending.remove(id) } ?: return
        handler.removeCallbacks(request.timeout)
        handler.post { request.callback(result) }
    }

    private fun failPendingRequestsForSession(session: GeckoSession) {
        val ids = synchronized(lock) {
            pending.filterValues { it.expectedSession === session }.keys.toList()
        }
        ids.forEach { complete(it, null) }
    }

    private fun failPendingRequests() {
        val ids = synchronized(lock) { pending.keys.toList() }
        ids.forEach { complete(it, null) }
    }
}
