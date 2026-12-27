package com.example.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Thread-safe connectivity observer that tracks validated internet networks and cleans up cleanly.
 */
class NetworkObserver(context: Context) {
    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val lock = Any()
    private val validNetworks = mutableSetOf<Network>()
    private val unmeteredNetworks = mutableSetOf<Network>()

    private val _isOnline = MutableStateFlow(checkCurrentConnectivity())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _isUnmetered = MutableStateFlow(checkCurrentUnmetered())
    val isUnmetered: StateFlow<Boolean> = _isUnmetered.asStateFlow()

    private var registered = false

    private fun hasValidatedInternet(caps: NetworkCapabilities?): Boolean {
        if (caps == null) return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val caps = runCatching { connectivityManager.getNetworkCapabilities(network) }.getOrNull()
            val valid = hasValidatedInternet(caps)
            val unmetered = valid &&
                caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
            updateNetwork(network, available = valid, unmetered = unmetered)
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            val hasInternet = hasValidatedInternet(networkCapabilities)
            val unmetered = hasInternet &&
                networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            updateNetwork(network, available = hasInternet, unmetered = unmetered)
        }

        override fun onLost(network: Network) {
            updateNetwork(network, available = false, unmetered = false)
        }
    }

    private fun updateNetwork(network: Network, available: Boolean, unmetered: Boolean) {
        val (online, hasUnmetered) = synchronized(lock) {
            if (available) {
                validNetworks.add(network)
            } else {
                validNetworks.remove(network)
            }
            if (available && unmetered) {
                unmeteredNetworks.add(network)
            } else {
                unmeteredNetworks.remove(network)
            }
            validNetworks.isNotEmpty() to unmeteredNetworks.isNotEmpty()
        }
        _isOnline.value = online
        _isUnmetered.value = hasUnmetered
    }

    private fun checkCurrentConnectivity(): Boolean = runCatching {
        val active = connectivityManager.activeNetwork ?: return false
        val caps = connectivityManager.getNetworkCapabilities(active) ?: return false
        hasValidatedInternet(caps)
    }.getOrDefault(false)

    private fun checkCurrentUnmetered(): Boolean = runCatching {
        val active = connectivityManager.activeNetwork ?: return false
        val caps = connectivityManager.getNetworkCapabilities(active) ?: return false
        hasValidatedInternet(caps) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }.getOrDefault(false)

    fun start() {
        synchronized(lock) {
            if (registered) return
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            runCatching {
                connectivityManager.registerNetworkCallback(request, callback)
                registered = true
            }
        }
        _isOnline.value = checkCurrentConnectivity()
        _isUnmetered.value = checkCurrentUnmetered()
    }

    fun stop() {
        synchronized(lock) {
            if (!registered) return
            runCatching { connectivityManager.unregisterNetworkCallback(callback) }
            validNetworks.clear()
            unmeteredNetworks.clear()
            registered = false
        }
    }
}
