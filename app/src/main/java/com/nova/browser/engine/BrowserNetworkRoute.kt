package com.nova.browser.engine

import java.net.InetAddress
import java.net.URI
import java.util.Locale

enum class BrowserNetworkRoute { DIRECT, ONE_VPN, TOR }

data class BrowserNetworkPlan(val engine: EngineType, val route: BrowserNetworkRoute)

/** Browser routes are scoped to the selected browser engine, never the whole device. */
object BrowserNetworkRoutingPolicy {
    fun blocksLoopbackDestination(route: BrowserNetworkRoute, url: String): Boolean {
        if (route == BrowserNetworkRoute.DIRECT) return false
        val host = runCatching { URI(url).host }.getOrNull()?.trim('[', ']')?.trimEnd('.')?.lowercase(Locale.ROOT) ?: return false
        if (host == "localhost" || host.endsWith(".localhost")) return true
        return if (host.contains(':') || host.all { it.isDigit() || it == '.' }) {
            runCatching { InetAddress.getByName(host).isLoopbackAddress }.getOrDefault(false)
        } else false
    }

    fun select(
        mode: TabMode,
        oneVpnEnabled: Boolean,
        engineOverride: EngineType? = null
    ): BrowserNetworkPlan = when {
        mode == TabMode.GUEST -> BrowserNetworkPlan(EngineType.GECKO, BrowserNetworkRoute.TOR)
        mode == TabMode.PRIVATE -> BrowserNetworkPlan(EngineType.GECKO, BrowserNetworkRoute.DIRECT)
        oneVpnEnabled -> BrowserNetworkPlan(EngineType.CEFRIUM, BrowserNetworkRoute.ONE_VPN)
        else -> BrowserNetworkPlan(engineOverride ?: EngineType.CEFRIUM, BrowserNetworkRoute.DIRECT)
    }
}

/** Ephemeral tabs retain their browser storage until the tab itself is closed. */
internal object BrowserEngineEvictionPolicy {
    fun canEvict(mode: TabMode?, isActive: Boolean): Boolean =
        !isActive && mode == TabMode.NORMAL
}
