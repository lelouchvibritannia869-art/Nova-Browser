package com.nova.browser.engine

import android.os.Handler
import android.os.Looper
import com.cefrium.CefriumBrowser
import com.cefrium.CefriumProfile
import java.util.UUID

/** Owns Cefrium proxy configuration, protected-route failures, and route cleanup. */
internal class CefriumNetworkRouteController(
    private val browser: CefriumBrowser,
    private val profile: CefriumProfile,
    private val route: BrowserNetworkRoute,
    private val onProxyFailure: (Int, Boolean) -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private val engineId = UUID.randomUUID().toString()

    @Volatile private var activeVpnHost: String? = null
    @Volatile private var activeVpnGeneration = 0L
    @Volatile private var protectedRouteFailed = false

    fun configure() {
        profile.setProxyErrorListener { failedBrowser, _, error, mainFrame ->
            CefriumProxyFailureRegistry.dispatch(failedBrowser, error, mainFrame)
        }
        when (route) {
            BrowserNetworkRoute.DIRECT -> {
                profile.clearProxy()
                OneVpnProxyProvider.clearActiveProfileHost(engineId)
                profile.setWebRtcIpHandlingPolicy(CefriumProfile.WEBRTC_DEFAULT)
            }
            BrowserNetworkRoute.ONE_VPN -> configureOneVpn()
            BrowserNetworkRoute.TOR -> {
                check(profile.setProxy("socks5://${TorProxyAvailability.SOCKS_HOST}:${TorProxyAvailability.SOCKS_PORT}")) {
                    "Cefrium rejected the Orbot SOCKS proxy; Guest mode browsing was stopped"
                }
                check(profile.setWebRtcIpHandlingPolicy(CefriumProfile.WEBRTC_DISABLE_NON_PROXIED_UDP)) {
                    "Cefrium could not disable WebRTC paths that bypass Tor"
                }
            }
        }
        registerProxyFailureCallback()
    }

    fun blocksRequest(url: String): Boolean = route != BrowserNetworkRoute.DIRECT &&
        (protectedRouteFailed || BrowserNetworkRoutingPolicy.blocksLoopbackDestination(route, url))

    fun beforeBrowserClose() {
        if (route == BrowserNetworkRoute.ONE_VPN) {
            OneVpnProxyProvider.clearActiveProfileHost(engineId, activeVpnGeneration)
        }
        CefriumProxyFailureRegistry.unregister(browser)
    }

    fun onBrowserCloseFailed() = registerProxyFailureCallback()

    fun close() {
        beforeBrowserClose()
    }

    private fun configureOneVpn() {
        activeVpnHost = OneVpnProxyProvider.initialHost()
        val initialHost = requireNotNull(activeVpnHost)
        check(profile.setProxy("https://$initialHost:443")) {
            "Cefrium rejected the 1VPN HTTPS proxy; browsing was stopped to prevent a direct connection"
        }
        check(profile.setWebRtcIpHandlingPolicy(CefriumProfile.WEBRTC_DISABLE_NON_PROXIED_UDP)) {
            "Cefrium could not disable WebRTC paths that bypass the 1VPN proxy"
        }
        activeVpnGeneration = OneVpnProxyProvider.setActiveProfileHost(engineId, initialHost)
        OneVpnProxyProvider.refreshHosts { host ->
            handler.post {
                if (!browser.isClosed() && host != activeVpnHost) {
                    val nextGeneration = OneVpnProxyProvider.updateActiveProfileHost(
                        engineId, activeVpnHost, host, activeVpnGeneration
                    ) {
                        val applied = profile.setProxy("https://$host:443")
                        if (applied) protectedRouteFailed = false
                        applied
                    }
                    if (nextGeneration != null) {
                        activeVpnHost = host
                        activeVpnGeneration = nextGeneration
                    }
                }
            }
        }
    }

    private fun registerProxyFailureCallback() {
        if (route != BrowserNetworkRoute.DIRECT) {
            CefriumProxyFailureRegistry.register(browser) { error, mainFrame ->
                protectedRouteFailed = true
                onProxyFailure(error, mainFrame)
            }
        }
    }
}
