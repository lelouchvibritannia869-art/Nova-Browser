package com.nova.browser.engine

import android.content.Context
import com.nova.browser.data.BrowserSettingsRepository
import com.nova.browser.data.FirewallRuleRepository
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import java.util.IdentityHashMap

/**
 * Bridges GeckoView's blocking webRequest extension to Nova's local domain policy.
 * Background messages are delivered at the extension level (not a session delegate),
 * and the policy state is owned by the runtime so one tab cannot invalidate another.
 */
object GeckoFirewallBridge {
    private const val EXTENSION_ID = "nova-firewall@nova.browser"
    private const val EXTENSION_URI = "resource://android/assets/nova_firewall/"
    private const val NATIVE_APP = "nova_firewall"

    private data class SessionState(
        val privateBrowsing: Boolean,
        var ready: Boolean = false
    )

    private data class RuntimePolicy(
        val context: Context,
        val rules: FirewallRuleRepository,
        var privateBrowsingAllowed: Boolean = false
    )

    private val lock = Any()
    private val sessions = IdentityHashMap<GeckoSession, SessionState>()
    private val extensions = IdentityHashMap<GeckoRuntime, WebExtension>()
    private val runtimePolicies = IdentityHashMap<GeckoRuntime, RuntimePolicy>()
    private val installing = IdentityHashMap<GeckoRuntime, Boolean>()
    private val waiters = IdentityHashMap<GeckoRuntime, MutableList<(Boolean) -> Unit>>()

    fun registerSession(
        runtime: GeckoRuntime,
        session: GeckoSession,
        context: Context,
        privateBrowsing: Boolean = false,
        onReady: (Boolean) -> Unit = {}
    ) {
        var startInstall = false
        val installed = synchronized(lock) {
            val app = context.applicationContext
            sessions[session] = SessionState(privateBrowsing)
            runtimePolicies.getOrPut(runtime) {
                RuntimePolicy(app, FirewallRuleRepository(app))
            }
            val existing = extensions[runtime]
            if (existing != null) {
                existing
            } else {
                waiters.getOrPut(runtime) { mutableListOf() }.add { success ->
                    val canAttach = synchronized(lock) {
                        success &&
                            sessions.containsKey(session) &&
                            extensions[runtime] != null &&
                            (!privateBrowsing || runtimePolicies[runtime]?.privateBrowsingAllowed == true)
                    }
                    if (canAttach) attachSession(runtime, session, onReady) else onReady(false)
                }
                if (installing[runtime] != true) {
                    installing[runtime] = true
                    startInstall = true
                }
                null
            }
        }

        if (installed != null) {
            val privateAllowed = synchronized(lock) {
                !privateBrowsing || runtimePolicies[runtime]?.privateBrowsingAllowed == true
            }
            if (privateAllowed) attachSession(runtime, session, onReady) else onReady(false)
            return
        }
        if (!startInstall) return

        runtime.webExtensionController.ensureBuiltIn(EXTENSION_URI, EXTENSION_ID).accept({ extension ->
            if (extension == null) {
                finishInstall(runtime, null, false)
            } else {
                val delegateInstalled = runCatching {
                    extension.setMessageDelegate(createRuntimeMessageDelegate(runtime), NATIVE_APP)
                }.isSuccess
                if (!delegateInstalled) {
                    finishInstall(runtime, null, false)
                } else {
                    runtime.webExtensionController.setAllowedInPrivateBrowsing(extension, true).accept(
                        { finishInstall(runtime, extension, true) },
                        { finishInstall(runtime, extension, false) }
                    )
                }
            }
        }, {
            finishInstall(runtime, null, false)
        })
    }

    private fun createRuntimeMessageDelegate(runtime: GeckoRuntime): WebExtension.MessageDelegate =
        object : WebExtension.MessageDelegate {
            override fun onMessage(
                nativeApp: String,
                message: Any,
                sender: WebExtension.MessageSender
            ): GeckoResult<Any>? {
                if (nativeApp != NATIVE_APP) {
                    return GeckoResult.fromValue(JSONObject().put("allowed", false) as Any)
                }
                val policy = synchronized(lock) { runtimePolicies[runtime] }
                    ?: return GeckoResult.fromValue(JSONObject().put("allowed", false) as Any)
                val request = message as? JSONObject
                    ?: return GeckoResult.fromValue(JSONObject().put("allowed", false) as Any)
                if (request.optString("type") != "check") {
                    return GeckoResult.fromValue(JSONObject().put("allowed", false) as Any)
                }

                val dataSaverBlocked = BrowserSettingsRepository(policy.context).read().dataSaver &&
                    DataSaverPolicy.shouldBlock(request.optString("resourceType"))
                val firewallBlocked = if (!BrowserFirewallRuntimeState.isEnabled(policy.context)) {
                    false
                } else {
                    val snapshot = policy.rules.policySnapshot()
                    BrowserFirewallPolicy.shouldBlock(
                        request.optString("url"),
                        snapshot.rules,
                        snapshot.available
                    )
                }
                if (firewallBlocked) BrowserFirewallRuntimeState.recordCustomRuleBlock(policy.context)
                return GeckoResult.fromValue(
                    JSONObject().put("allowed", !dataSaverBlocked && !firewallBlocked) as Any
                )
            }
        }

    private fun finishInstall(
        runtime: GeckoRuntime,
        extension: WebExtension?,
        privateBrowsingAllowed: Boolean
    ) {
        val callbacks = synchronized(lock) {
            installing.remove(runtime)
            if (extension != null) {
                extensions[runtime] = extension
                runtimePolicies[runtime]?.privateBrowsingAllowed = privateBrowsingAllowed
            }
            waiters.remove(runtime)?.toList().orEmpty()
        }
        callbacks.forEach { it(extension != null) }
    }

    private fun attachSession(
        runtime: GeckoRuntime,
        session: GeckoSession,
        onReady: (Boolean) -> Unit
    ) {
        val canAttach = synchronized(lock) {
            val state = sessions[session] ?: return@synchronized false
            val policy = runtimePolicies[runtime]
            !state.privateBrowsing || policy?.privateBrowsingAllowed == true
        }
        if (!canAttach) {
            onReady(false)
            return
        }
        synchronized(lock) { sessions[session]?.ready = true }
        onReady(true)
    }

    fun isReady(session: GeckoSession): Boolean = synchronized(lock) {
        sessions[session]?.ready == true
    }

    fun unregisterSession(session: GeckoSession) {
        synchronized(lock) { sessions.remove(session) }
    }
}
