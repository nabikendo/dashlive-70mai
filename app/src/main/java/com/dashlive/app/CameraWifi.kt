package com.dashlive.app

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler

/**
 * Acha o Wi-Fi da câmera e prende o app nele. Esse Wi-Fi não tem internet: sem prender, o Android pode mandar
 * o tráfego por outra rede e o vídeo nunca abre. Os avisos chegam na thread da tela, só entre [start] e [stop].
 */
internal class CameraWifi(
    private val cm: ConnectivityManager,
    private val handler: Handler,
    private val source: CameraSource,
    /** Entrou no Wi-Fi da câmera ([CameraSource.detectedIp] já é o dela). */
    private val onCamera: () -> Unit,
    /** Entrou num Wi-Fi que não é a câmera (ex.: o de casa, quando a câmera desliga). */
    private val onOther: () -> Unit,
    private val onLost: () -> Unit,
    private val isCamera: (Network, gateway: String) -> Boolean = { n, ip -> CameraApi.isCamera(n, ip) },
) {
    /** A rede da câmera, enquanto conectado nela. */
    var network: Network? = null
        private set
    /** O aparelho está num Wi-Fi que não é a câmera. */
    var elsewhere = false
        private set
    private var callback: ConnectivityManager.NetworkCallback? = null

    fun start() {
        // O pedido casa com QUALQUER Wi-Fi, inclusive o de casa: confirma que é a câmera antes de usar o
        // gateway como endereço dela
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                Thread {
                    val gateway = gatewayOf(network)
                    val camera = source.manual || (gateway != null && isCamera(network, gateway))
                    handler.post { if (callback === this) { if (camera) found(network, gateway) else other(network) } }
                }.start()
            }

            override fun onLost(network: Network) {
                handler.post { if (callback === this && network == this@CameraWifi.network) lost() }
            }
        }
        callback = cb
        cm.requestNetwork(request, cb)
    }

    fun stop() {
        callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        callback = null
        // na volta o aparelho pode estar em outro Wi-Fi: o que se sabia não vale mais
        network = null
        elsewhere = false
        cm.bindProcessToNetwork(null)
    }

    private fun found(n: Network, gateway: String?) {
        elsewhere = false
        network = n
        cm.bindProcessToNetwork(n)
        source.detectedIp = gateway
        onCamera()
    }

    private fun other(n: Network) {
        if (source.phoneCam) return // teste com a câmera do celular: não há Wi-Fi da câmera a procurar
        if (network != null && network != n) return // a câmera continua conectada
        elsewhere = true
        network = null
        cm.bindProcessToNetwork(null)
        onOther()
    }

    private fun lost() {
        network = null
        cm.bindProcessToNetwork(null)
        onLost()
    }

    /** A câmera é o roteador da própria rede Wi-Fi: seu IP é o gateway. */
    private fun gatewayOf(n: Network): String? {
        val lp = cm.getLinkProperties(n) ?: return null
        lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is java.net.Inet4Address }
            ?.gateway?.hostAddress?.let { if (it != "0.0.0.0") return it }
        if (Build.VERSION.SDK_INT >= 30) lp.dhcpServerAddress?.hostAddress?.let { return it }
        return null
    }
}
