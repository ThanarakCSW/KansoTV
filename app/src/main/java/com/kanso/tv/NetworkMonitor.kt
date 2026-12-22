package com.kanso.tv

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * Lifecycle-aware network monitor using ConnectivityManager callbacks (no polling or services).
 */
class NetworkMonitor(
    context: Context,
    private val onStateChanged: (NetworkStatus) -> Unit
) {

    data class NetworkStatus(
        val isConnected: Boolean,
        val transport: Transport,
        val wifiSsid: String? = null
    )

    enum class Transport {
        NONE,
        WIFI,
        ETHERNET,
        OTHER
    }

    private val appContext = context.applicationContext
    private val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var registered = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = postCurrentStatus()
        override fun onLost(network: Network) = postCurrentStatus()
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = postCurrentStatus()
    }

    fun start() {
        postCurrentStatus()
        val manager = cm ?: return
        if (registered) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                manager.registerDefaultNetworkCallback(networkCallback)
            } else {
                val request = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                manager.registerNetworkCallback(request, networkCallback)
            }
            registered = true
        } catch (_: Throwable) {
            registered = false
        }
    }

    fun stop() {
        mainHandler.removeCallbacksAndMessages(null)
        val manager = cm ?: return
        if (!registered) return
        try {
            manager.unregisterNetworkCallback(networkCallback)
        } catch (_: Throwable) {
        } finally {
            registered = false
        }
    }

    private fun postCurrentStatus() {
        mainHandler.removeCallbacks(updateRunnable)
        mainHandler.post(updateRunnable)
    }

    private val updateRunnable = Runnable {
        onStateChanged(readCurrentStatus())
    }

    @Suppress("DEPRECATION")
    private fun readCurrentStatus(): NetworkStatus {
        val manager = cm ?: return NetworkStatus(false, Transport.NONE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val active = manager.activeNetwork ?: return NetworkStatus(false, Transport.NONE)
            val caps = manager.getNetworkCapabilities(active) ?: return NetworkStatus(false, Transport.NONE)
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                return NetworkStatus(false, Transport.NONE)
            }
            return when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
                    NetworkStatus(true, Transport.WIFI, readWifiSsid())
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
                    NetworkStatus(true, Transport.ETHERNET)
                else ->
                    NetworkStatus(true, Transport.OTHER)
            }
        } else {
            val info = manager.activeNetworkInfo
            if (info == null || !info.isConnected) {
                return NetworkStatus(false, Transport.NONE)
            }
            return when (info.type) {
                ConnectivityManager.TYPE_WIFI -> NetworkStatus(true, Transport.WIFI, readWifiSsid())
                ConnectivityManager.TYPE_ETHERNET -> NetworkStatus(true, Transport.ETHERNET)
                else -> NetworkStatus(true, Transport.OTHER)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun readWifiSsid(): String? {
        return try {
            val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
            val raw = wm.connectionInfo?.ssid ?: return null
            val cleaned = raw.trim().removePrefix("\"").removeSuffix("\"")
            if (cleaned.isEmpty() || cleaned == "<unknown ssid>" || cleaned == "0x") null else cleaned
        } catch (_: Throwable) {
            null
        }
    }
}
