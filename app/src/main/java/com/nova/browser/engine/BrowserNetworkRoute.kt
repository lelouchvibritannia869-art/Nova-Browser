package com.nova.browser.engine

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
    fun shouldApplyDataSaver(enabled: Boolean, route: BrowserNetworkRoute): Boolean =
        enabled && route != BrowserNetworkRoute.TOR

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
