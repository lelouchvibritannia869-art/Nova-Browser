package com.nova.browser

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities

/**
 * Owns registration and cleanup of the default-network callback used by Nova's
 * native home page. UI updates are delegated to the Activity callback.
 */
internal class HomeConnectivityMonitor(
    context: Context,
    private val onConnectivityChanged: () -> Unit
) {
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    fun start() {
        if (networkCallback != null) return
        val manager = connectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = onConnectivityChanged()
            override fun onLost(network: Network) = onConnectivityChanged()
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
                onConnectivityChanged()
        }
        runCatching { manager.registerDefaultNetworkCallback(callback) }
            .onSuccess { networkCallback = callback }
    }

    fun stop() {
        val callback = networkCallback ?: return
        connectivityManager?.let { manager ->
            runCatching { manager.unregisterNetworkCallback(callback) }
        }
        networkCallback = null
    }
}
