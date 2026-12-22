package com.hermes.client.data.network

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Initial snapshot is a baseline, not evidence of a recovered route. */
interface DefaultNetworkChanges {
    fun changes(): Flow<Boolean>
}

internal fun ConnectivityManager.defaultNetworkChanges(): Flow<Boolean> = callbackFlow {
    val manager = this@defaultNetworkChanges
    var current = manager.activeNetwork
    var usable = manager.getNetworkCapabilities(current)
        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val next = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            if (network == current && next == usable) return
            current = network
            usable = next
            trySend(next)
        }

        override fun onLost(network: Network) {
            if (network != current) return
            current = null
            usable = false
            trySend(false)
        }
    }
    try {
        manager.registerDefaultNetworkCallback(callback)
    } catch (_: RuntimeException) {
        // Monitoring is optional. Existing backoff and manual recovery remain available.
        close()
        return@callbackFlow
    }
    awaitClose { manager.unregisterNetworkCallback(callback) }
}
