package com.example.npucourse.data.auth

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.example.npucourse.domain.auth.CampusNetworkEnvironment
import com.example.npucourse.domain.auth.CampusRouteMemory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object CampusNetwork {
    val routes = CampusRouteMemory()
    private val state = MutableStateFlow(CampusNetworkEnvironment())
    val environment = state.asStateFlow()

    fun start(context: Context) {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return
        var defaultNetwork = manager.activeNetwork
        var defaultCapabilities = manager.getNetworkCapabilities(defaultNetwork)
        val vpnConnections = mutableSetOf<Network>()
        fun publish() {
            val network = defaultNetwork
            val capabilities = defaultCapabilities
            val next = CampusNetworkEnvironment(
                network = network?.networkHandle,
                wifi = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true,
                cellular = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true,
                vpn = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true || vpnConnections.isNotEmpty(),
                validated = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            )
            routes.update(next)
            state.value = next
        }
        val lock = Any()
        publish()
        manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                synchronized(lock) {
                    defaultNetwork = network
                    defaultCapabilities = networkCapabilities
                    publish()
                }
            }

            override fun onLost(network: Network) {
                synchronized(lock) {
                    if (defaultNetwork != network) return
                    defaultNetwork = null
                    defaultCapabilities = null
                    publish()
                }
            }
        })
        val vpnRequest = NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN).build()
        manager.registerNetworkCallback(vpnRequest, object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                synchronized(lock) { if (vpnConnections.add(network)) publish() }
            }

            override fun onLost(network: Network) {
                synchronized(lock) { if (vpnConnections.remove(network)) publish() }
            }
        })
    }
}
