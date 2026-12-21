package com.nova.browser.engine

import android.app.Activity

internal data class BrowserEngineInstance(
    val engine: BrowserEngine,
    val route: BrowserNetworkRoute
)

/** Creates the correct engine only for normal tabs; isolated modes use IsolatedGeckoActivity. */
internal class BrowserEngineFactory(private val activity: Activity) {
    fun create(tab: BrowserTab, oneVpnEnabled: Boolean): BrowserEngineInstance {
        require(tab.mode == TabMode.NORMAL) {
            "Private and Guest Gecko sessions must run in the isolated Gecko process."
        }
        val plan = BrowserNetworkRoutingPolicy.select(
            tab.mode, oneVpnEnabled, if (tab.engineOverride) tab.engine else null
        )
        val engine = when (plan.engine) {
            EngineType.CEFRIUM -> CefriumBrowserEngine(activity, plan.route)
            EngineType.GECKO -> GeckoBrowserEngine(activity)
        }
        return BrowserEngineInstance(engine, plan.route)
    }
}
