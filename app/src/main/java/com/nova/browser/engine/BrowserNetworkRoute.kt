package com.nova.browser.engine

enum class BrowserNetworkRoute { DIRECT, ONE_VPN, TOR }

data class BrowserNetworkPlan(val engine: EngineType, val route: BrowserNetworkRoute)
