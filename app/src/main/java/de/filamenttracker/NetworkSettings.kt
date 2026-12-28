package de.filamenttracker

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit

class NetworkSettings(context: Context) {
    private val preferences = context.getSharedPreferences("network-settings", Context.MODE_PRIVATE)
    private val mutableWifiOnly = MutableStateFlow(preferences.getBoolean("wifi-only", false))
    val wifiOnly = mutableWifiOnly.asStateFlow()

    @Synchronized
    fun setWifiOnly(enabled: Boolean) {
        if (!preferences.edit().putBoolean("wifi-only", enabled).commit()) {
            throw IOException("Die WLAN-Einstellung konnte nicht gespeichert werden.")
        }
        mutableWifiOnly.value = enabled
    }
}

class WifiRequiredException : IOException(
    "Nur WLAN ist aktiviert. Bitte mit WLAN verbinden. VPN-Verbindungen werden in diesem Modus nicht verwendet."
)

class WifiNetworkPolicy(context: Context, private val settings: NetworkSettings) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    fun clientForRequest(base: OkHttpClient): OkHttpClient {
        if (!settings.wifiOnly.value) return base
        val network = connectivity.activeNetwork ?: throw WifiRequiredException()
        val capabilities = connectivity.getNetworkCapabilities(network) ?: throw WifiRequiredException()
        if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
            !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        ) throw WifiRequiredException()

        // Bind DNS and sockets, not just the initial check, so Wi-Fi loss cannot fall back to mobile.
        return base.newBuilder()
            .socketFactory(network.socketFactory)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> = network.getAllByName(hostname).toList()
            })
            .connectionPool(ConnectionPool(0, 1, TimeUnit.MINUTES))
            .build()
    }
}
