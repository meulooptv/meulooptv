package br.com.meulooptv.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import br.com.meulooptv.core.AppLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Observa a conexão de rede (Wi-Fi/Ethernet). Registrar em onStart e liberar em onStop. */
class ConnectivityMonitor(context: Context) {

    private val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val _online = MutableStateFlow(isOnlineNow())
    val online: StateFlow<Boolean> = _online.asStateFlow()
    private var registered = false

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _online.value = true
        }

        override fun onLost(network: Network) {
            _online.value = isOnlineNow(excluding = network)
        }
    }

    fun start() {
        if (registered) return
        try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(request, callback)
            registered = true
            _online.value = isOnlineNow()
        } catch (t: Throwable) {
            AppLog.w("Não foi possível monitorar a rede", t)
        }
    }

    fun stop() {
        if (!registered) return
        registered = false
        try {
            cm.unregisterNetworkCallback(callback)
        } catch (t: Throwable) {
            AppLog.w("Falha ao liberar o monitor de rede", t)
        }
    }

    fun isOnlineNow(excluding: Network? = null): Boolean {
        val network = cm.activeNetwork ?: return false
        if (network == excluding) return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun transportLabel(): String {
        val network = cm.activeNetwork ?: return "Sem conexão"
        val caps = cm.getNetworkCapabilities(network) ?: return "Sem conexão"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Cabo (Ethernet)"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Rede móvel"
            else -> "Outra"
        }
    }
}
