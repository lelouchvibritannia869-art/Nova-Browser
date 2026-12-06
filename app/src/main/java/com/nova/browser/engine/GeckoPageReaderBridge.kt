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
 * Keeps native ports bound to the exact GeckoSession that opened them.
 * Mutating page actions are never replayed after a port disconnect because their outcome may be unknown.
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
        val message: JSONObject,
        val expectedResponseType: String,
        val expectedActionType: String?,
        val retryOnDisconnect: Boolean,
        var sentPort: WebExtension.Port? = null
    )

    fun registerSession(session: GeckoSession, ownerId: String) {
        val extension = synchronized(lock) {
            registeredSessions[session] = ownerId
            installedExtension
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
                request.expectedResponseType -> {
                    val validAcknowledgement = if (request.expectedActionType == null) {
                        payload.optString("url") == request.expectedUrl &&
                            runCatching(request.isStillCurrent).getOrDefault(false)
                    } else {
                        // The page script verified requestUrl before execution; url may change after a click.
                        payload.optString("requestUrl") == request.expectedUrl &&
                            payload.optString("action") == request.expectedActionType &&
                            isHttpUrl(payload.optString("url"))
                    }
                    if (!validAcknowledgement || !isRegisteredSession(session)) {
                        complete(requestId, null)
                        return
                    }
                    if (request.expectedActionType != null && payload.optString("action") != request.expectedActionType) {
                        complete(requestId, null)
                        return
                    }

                    if (request.expectedResponseType == "page_text" || request.expectedResponseType == "agent_page_context") {
                        val title = payload.optString("title").trim()
                        val text = payload.optString("text").trim()
                        val result = listOf(title, text)
                            .filter { it.isNotBlank() }
                            .joinToString("\n\n")
                            .take(16_000)
                        complete(requestId, result.takeIf { it.isNotBlank() })
                    } else {
                        complete(requestId, payload.toString())
                    }
                }
            }
        }

        override fun onDisconnect(port: WebExtension.Port) {
            val nonRetryable = synchronized(lock) {
                val session = sessionsByPort.remove(port) ?: return
                if (portsBySession[session] === port) portsBySession.remove(session)
                val failed = mutableListOf<String>()
                pending.forEach { (id, request) ->
                    if (request.sentPort === port) {
                        if (request.retryOnDisconnect) request.sentPort = null else failed += id
                    }
                }
                failed
            }
            // Do not automatically replay a click, text entry or form submission.
            nonRetryable.forEach { complete(it, null) }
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
                val failedRequests = synchronized(lock) {
                    if (!registeredSessions.containsKey(expectedSession)) return
                    val failed = mutableListOf<String>()
                    val old = portsBySession.put(expectedSession, port)
                    if (old != null && old !== port) {
                        sessionsByPort.remove(old)
                        pending.forEach { (id, request) ->
                            if (request.sentPort === old) {
                                if (request.retryOnDisconnect) request.sentPort = null
                                else failed += id
                            }
                        }
                    }
                    sessionsByPort[port] = expectedSession
                    failed
                }
                failedRequests.forEach { complete(it, null) }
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
        if (!isHttpUrl(url)) {
            callback(null)
            return
        }
        enqueueRequest(
            runtime, session, url, ownerId, isStillCurrent, callback,
            message = JSONObject().put("type", "extract"),
            expectedResponseType = "page_text",
            expectedActionType = null,
            retryOnDisconnect = true
        )
    }

    /** Reads page text plus safe editable-field labels for explicit agent planning only. */
    fun requestAgentPageContext(
        runtime: GeckoRuntime,
        session: GeckoSession,
        url: String,
        ownerId: String,
        isStillCurrent: () -> Boolean,
        callback: (String?) -> Unit
    ) {
        if (!isHttpUrl(url)) { callback(null); return }
        enqueueRequest(
            runtime, session, url, ownerId, isStillCurrent, callback,
            message = JSONObject().put("type", "extract_agent_context"),
            expectedResponseType = "agent_page_context",
            expectedActionType = null,
            retryOnDisconnect = true
        )
    }

    /** Sends one allow-listed DOM action. The returned function cancels the pending native response. */
    fun requestAgentAction(
        runtime: GeckoRuntime,
        session: GeckoSession,
        url: String,
        ownerId: String,
        isStillCurrent: () -> Boolean,
        action: BrowserPageAction,
        callback: (String?) -> Unit
    ): () -> Unit {
        val normalizedAction = action.normalized()
        val validation = BrowserPageActionValidator.validate(normalizedAction)
        if (validation != null || !isHttpUrl(url)) {
            handler.post { callback(null) }
            return {}
        }
        val message = JSONObject()
            .put("type", "agent_action")
            .put("action", normalizedAction.type.name)
            .put("selector", normalizedAction.selector)
            .put("targetText", normalizedAction.targetText)
            .put("fieldLabel", normalizedAction.fieldLabel)
            .put("text", normalizedAction.text)
            .put("direction", normalizedAction.direction)
            .put("pixels", normalizedAction.pixels)
        return enqueueRequest(
            runtime, session, url, ownerId, isStillCurrent, callback,
            message = message,
            expectedResponseType = "agent_action_result",
            expectedActionType = normalizedAction.type.name,
            retryOnDisconnect = false
        )
    }

    private fun enqueueRequest(
        runtime: GeckoRuntime,
        session: GeckoSession,
        url: String,
        ownerId: String,
        isStillCurrent: () -> Boolean,
        callback: (String?) -> Unit,
        message: JSONObject,
        expectedResponseType: String,
        expectedActionType: String?,
        retryOnDisconnect: Boolean
    ): () -> Unit {
        val requestId = UUID.randomUUID().toString()
        val timeout = Runnable { complete(requestId, null) }
        val outbound = JSONObject(message.toString())
            .put("requestId", requestId)
            .put("url", url)
        val accepted = synchronized(lock) {
            if (!GeckoPageReaderSessionPolicy.canRead(session, registeredSessions.keys) ||
                registeredSessions[session] != ownerId
            ) false else {
                pending[requestId] = PendingRequest(
                    ownerId, session, url, isStillCurrent, callback, timeout,
                    outbound, expectedResponseType, expectedActionType, retryOnDisconnect
                )
                true
            }
        }
        if (!accepted) {
            handler.post { callback(null) }
            return {}
        }
        handler.postDelayed(timeout, REQUEST_TIMEOUT_MS)
        ensureInstalled(runtime)
        sendPendingRequests()
        return { complete(requestId, null) }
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
                    { finishInstall() }, { finishInstall() }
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
                if (request.sentPort != null) null else Triple(id, request, port)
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
                } else false
            }
            if (shouldSend) {
                runCatching { port.postMessage(JSONObject(request.message.toString())) }
                    .onFailure {
                        if (request.retryOnDisconnect) {
                            synchronized(lock) {
                                if (pending[id] === request && request.sentPort === port) request.sentPort = null
                            }
                        } else complete(id, null)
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
        val ids = synchronized(lock) { pending.filterValues { it.expectedSession === session }.keys.toList() }
        ids.forEach { complete(it, null) }
    }

    private fun failPendingRequests() {
        val ids = synchronized(lock) { pending.keys.toList() }
        ids.forEach { complete(it, null) }
    }

    private fun isHttpUrl(url: String): Boolean = url.startsWith("https://") || url.startsWith("http://")
}
