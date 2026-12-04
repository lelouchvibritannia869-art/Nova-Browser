package com.nova.browser.engine

import android.content.Context
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import java.util.IdentityHashMap

/**
 * Bridges GeckoView's blocking webRequest extension to Nova's local domain policy.
 * The extension asks the embedder for each HTTP(S) subresource decision; policy
 * evaluation uses cached rules and never stores request URLs.
 */
object GeckoFirewallBridge {
    private const val EXTENSION_ID = "nova-firewall@nova.browser"
    private const val EXTENSION_URI = "resource://android/assets/nova_firewall/"
    private const val NATIVE_APP = "nova_firewall"

    private data class SessionState(
        val context: Context,
        val rules: com.nova.browser.data.FirewallRuleRepository,
        var ready: Boolean = false
    )

    private val lock = Any()
    private val sessions = IdentityHashMap<GeckoSession, SessionState>()
    private val extensions = IdentityHashMap<GeckoRuntime, WebExtension>()
    private val installing = IdentityHashMap<GeckoRuntime, Boolean>()
    private val waiters = IdentityHashMap<GeckoRuntime, MutableList<(Boolean) -> Unit>>()

    fun registerSession(
        runtime: GeckoRuntime,
        session: GeckoSession,
        context: Context,
        onReady: (Boolean) -> Unit = {}
    ) {
        synchronized(lock) {
            sessions[session] = SessionState(
                context.applicationContext,
                com.nova.browser.data.FirewallRuleRepository(context.applicationContext)
            )
            extensions[runtime]?.let { extension ->
                attachSession(runtime, session, extension, onReady)
                return
            }
            waiters.getOrPut(runtime) { mutableListOf() }.add { success ->
                if (!success) {
                    onReady(false)
                } else {
                    val installed = synchronized(lock) { extensions[runtime] }
                    if (installed == null) onReady(false)
                    else attachSession(runtime, session, installed, onReady)
                }
            }
            if (installing[runtime] == true) return
            installing[runtime] = true
        }

        runtime.webExtensionController.ensureBuiltIn(EXTENSION_URI, EXTENSION_ID).accept({ extension ->
            if (extension == null) {
                finishInstall(runtime, null)
            } else {
                runtime.webExtensionController.setAllowedInPrivateBrowsing(extension, true).accept(
                    { finishInstall(runtime, extension) },
                    { finishInstall(runtime, extension) }
                )
            }
        }, {
            finishInstall(runtime, null)
        })
    }

    private fun finishInstall(runtime: GeckoRuntime, extension: WebExtension?) {
        val callbacks = synchronized(lock) {
            installing.remove(runtime)
            if (extension != null) extensions[runtime] = extension
            waiters.remove(runtime)?.toList().orEmpty()
        }
        callbacks.forEach { it(extension != null) }
    }

    private fun attachSession(
        runtime: GeckoRuntime,
        session: GeckoSession,
        extension: WebExtension,
        onReady: (Boolean) -> Unit
    ) {
        val state = synchronized(lock) { sessions[session] }
        if (state == null) {
            onReady(false)
            return
        }
        val delegate = object : WebExtension.MessageDelegate {
            override fun onMessage(
                nativeApp: String,
                message: Any,
                sender: WebExtension.MessageSender
            ): GeckoResult<Any>? {
                if (nativeApp != NATIVE_APP || synchronized(lock) { !sessions.containsKey(session) }) {
                    return GeckoResult.fromValue(JSONObject().put("allowed", false))
                }
                val request = message as? JSONObject
                    ?: return GeckoResult.fromValue(JSONObject().put("allowed", false))
                if (request.optString("type") != "check") {
                    return GeckoResult.fromValue(JSONObject().put("allowed", false))
                }
                val url = request.optString("url")
                val context = state.context
                val enabled = BrowserFirewallRuntimeState.isEnabled(context)
                val blocked = enabled && BrowserFirewallPolicy.shouldBlock(url, state.rules.rulesForRequest(), state.rules.hasUsablePolicy())
                if (blocked) BrowserFirewallRuntimeState.recordCustomRuleBlock(context)
                return GeckoResult.fromValue(JSONObject().put("allowed", !blocked) as Any)
            }
        }
        runCatching {
            session.webExtensionController.setMessageDelegate(extension, delegate, NATIVE_APP)
            synchronized(lock) { sessions[session]?.ready = true }
            onReady(true)
        }.onFailure {
            onReady(false)
        }
    }

    fun isReady(session: GeckoSession): Boolean = synchronized(lock) {
        sessions[session]?.ready == true
    }

    fun unregisterSession(session: GeckoSession) {
        synchronized(lock) { sessions.remove(session) }
    }
}
