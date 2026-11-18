package com.midknightltd.hybridkit.base

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.midknightltd.hybridkit.core.SignalSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Watches the phone's network and says whether there is a validated internet connection. */
class AndroidSignal(context: Context) : SignalSource {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val state = MutableStateFlow(current())
    override val online: StateFlow<Boolean> get() = state

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { state.value = current() }
        override fun onLost(network: Network) { state.value = current() }
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { state.value = current() }
    }

    init {
        runCatching { cm?.registerDefaultNetworkCallback(callback) }
    }

    private fun current(): Boolean {
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun stop() {
        runCatching { cm?.unregisterNetworkCallback(callback) }
    }
}
