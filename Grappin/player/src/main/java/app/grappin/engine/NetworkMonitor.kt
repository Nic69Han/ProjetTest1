package app.grappin.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import app.grappin.player.NetworkState

class NetworkMonitor(context: Context) : NetworkState {
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    @Volatile var onChange: (() -> Unit)? = null

    // The callback is registered once for the life of the process (the monitor is an application singleton, and the
    // engine needs the events as long as the process runs), so there is nothing to unregister.
    init {
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { onChange?.invoke() }
                override fun onLost(network: Network) { onChange?.invoke() }
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { onChange?.invoke() }
            })
        }
    }

    /** True on a connection that is not billed by the amount (Wi-Fi, Ethernet; a metered hotspot is not). False when there is none. */
    override fun isUnmetered(): Boolean {
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) } ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    override fun isAllowed(wifiOnly: Boolean): Boolean {
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        if (!wifiOnly) return true
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }
}
