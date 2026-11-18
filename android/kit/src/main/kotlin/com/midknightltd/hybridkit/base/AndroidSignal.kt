package com.midknightltd.hybridkit.base

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.midknightltd.hybridkit.core.SignalSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Online from what the default network callbacks pass in. Android's NetworkCallback page says a ConnectivityManager
 * read inside a callback "may return an outdated or even a null object", and getActiveNetwork() is null while the
 * network is blocked for the app, so a read there could leave the app offline on a working network.
 */
class SignalState(initial: Boolean) {
    private var validated = initial
    private var blocked = false
    private val state = MutableStateFlow(initial)
    val online: StateFlow<Boolean> get() = state

    fun capabilities(internet: Boolean, validated: Boolean) { this.validated = internet && validated; publish() }
    fun blocked(blocked: Boolean) { this.blocked = blocked; publish() }
    fun lost() { validated = false; publish() }
    private fun publish() { state.value = validated && !blocked }
}

/** Watches the phone's default network and says whether there is a validated internet connection the app may use. */
class AndroidSignal(context: Context) : SignalSource {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val signal = SignalState(initial = startValue())
    override val online: StateFlow<Boolean> get() = signal.online

    private val callback = object : ConnectivityManager.NetworkCallback() {
        // From Android 8, onAvailable is always followed by onCapabilitiesChanged, which carries the answer.
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            signal.capabilities(
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
            )
        }
        override fun onBlockedStatusChanged(network: Network, blocked: Boolean) { signal.blocked(blocked) }
        override fun onLost(network: Network) { signal.lost() }
    }

    init {
        runCatching { cm?.registerDefaultNetworkCallback(callback) }
    }

    /** One read before the callbacks start; the first callbacks replace it within moments. */
    private fun startValue(): Boolean {
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun stop() {
        runCatching { cm?.unregisterNetworkCallback(callback) }
    }
}
