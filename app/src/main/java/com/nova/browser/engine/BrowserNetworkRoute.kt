package com.nova.browser.engine

import java.net.InetAddress
import java.net.URI

/** Network route is selected per browser profile, never at the Android device level. */
enum class BrowserNetworkRoute {
    DIRECT,
    ONE_VPN,
    TOR
}

data class BrowserNetworkPlan(
    val engine: EngineType,
    val route: BrowserNetworkRoute
)

/**
 * Keeps network routes bound to the intended browser mode:
 * - Tor is exclusive to Guest mode.
 * - 1VPN applies to regular tabs and forces the engine with supported HTTPS proxy auth.
 * - Private tabs remain on their isolated GeckoView path.
 */
object BrowserNetworkRoutingPolicy {
    /** Protected proxy routes must never be used to reach services on the device itself. */
    fun blocksLoopbackDestination(route: BrowserNetworkRoute, url: String): Boolean {
        if (route == BrowserNetworkRoute.DIRECT) return false
        val host = runCatching { URI(url).host }.getOrNull()
            ?.trim('[', ']')?.trimEnd('.')?.lowercase() ?: return false
        if (host == "localhost" || host.endsWith(".localhost")) return true
        if (host.contains(':') || host.all { it.isDigit() || it == '.' }) {
            return runCatching { InetAddress.getByName(host).isLoopbackAddress }.getOrDefault(false)
        }
        return false
    }
    fun select(
        mode: TabMode,
        oneVpnEnabled: Boolean,
        engineOverride: EngineType? = null
    ): BrowserNetworkPlan = when {
        mode == TabMode.GUEST -> BrowserNetworkPlan(EngineType.CEFRIUM, BrowserNetworkRoute.TOR)
        mode == TabMode.PRIVATE -> BrowserNetworkPlan(EngineType.GECKO, BrowserNetworkRoute.DIRECT)
        oneVpnEnabled -> BrowserNetworkPlan(EngineType.CEFRIUM, BrowserNetworkRoute.ONE_VPN)
        else -> BrowserNetworkPlan(
            engineOverride ?: EngineSelectionPolicy.preferredEngine(mode),
            BrowserNetworkRoute.DIRECT
        )
    }
}

/** Ephemeral tabs retain their browser storage until the tab itself is closed. */
internal object BrowserEngineEvictionPolicy {
    fun canEvict(mode: TabMode?, isActive: Boolean): Boolean =
        !isActive && mode == TabMode.NORMAL
}
