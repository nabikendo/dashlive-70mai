package com.dashlive.app

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.Handler
import android.os.PatternMatcher
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresApi
import java.net.Inet4Address
import java.util.concurrent.atomic.AtomicInteger

/**
 * Acha o Wi-Fi da câmera e prende o app nele. Esse Wi-Fi não tem internet: sem prender, o Android pode mandar
 * o tráfego por outra rede e o vídeo nunca abre. Há dois caminhos até a câmera:
 * - a pessoa (ou o Android) entra na rede dela pelas configurações, como em qualquer Wi-Fi;
 * - o próprio app pede a rede ([join], Android 10+). Na primeira vez o Android pergunta se pode; depois, do
 *   Android 13 em diante, entra sem perguntar sempre que a câmera liga ([automatic]), mesmo com um Wi-Fi com
 *   internet por perto. Ao sair do app a rede é solta e o aparelho volta para a internet.
 *
 * Os avisos chegam na thread da tela, só entre [start] e [stop].
 */
internal class CameraWifi(
    private val cm: ConnectivityManager,
    private val handler: Handler,
    private val source: CameraSource,
    private val saved: SavedWifi,
    /** O Wi-Fi do aparelho está ligado. */
    private val wifiOn: () -> Boolean,
    /** Entrou no Wi-Fi da câmera ([CameraSource.detectedIp] já é o dela). */
    private val onCamera: () -> Unit,
    /** Entrou num Wi-Fi que não é a câmera (ex.: o de casa, quando a câmera desliga). */
    private val onOther: () -> Unit,
    private val onLost: () -> Unit,
    /** O pedido do app não deu certo: senha errada, câmera longe ou a pessoa cancelou a pergunta do Android. */
    private val onRefused: () -> Unit,
    private val isCamera: (Network, gateway: String) -> Boolean = { n, ip -> CameraApi.isCamera(n, ip) },
    private val nameOf: (Network, gateway: String) -> String? = CameraApi::wifiName,
) {
    /** A rede da câmera, enquanto conectado nela. */
    var network: Network? = null
        private set
    private var other: Network? = null
    /** O aparelho está num Wi-Fi que não é a câmera. */
    val elsewhere get() = network == null && other != null

    /** Espera qualquer Wi-Fi; existe entre [start] e [stop]. */
    private var watch: Watch? = null
    /** O pedido do app para entrar na câmera, e a rede que ele trouxe. */
    private var own: Own? = null
    private var joined: Network? = null
    private var askedAt = 0L
    private var failures = 0
    /** O app já entrou sozinho desde que abriu: uma falha depois disso é da câmera, não da permissão. */
    private var worked = false

    /** Saiu da câmera para o aparelho usar a internet ([pause]). */
    var paused = false
        private set
    /** Foi o app que pôs o aparelho no Wi-Fi da câmera. */
    val holding get() = joined != null
    /** O app entra sozinho assim que a câmera ligar. */
    val automatic: Boolean
        get() = Build.VERSION.SDK_INT >= 33 && !paused && failures < MAX_FAILURES && !source.phoneCam && !source.manual &&
            saved.auto && saved.approved && saved.name.isNotBlank() && saved.password.isNotBlank()

    fun start() {
        handler.removeCallbacks(release)
        paused = false
        failures = 0
        // O pedido casa com QUALQUER Wi-Fi, inclusive o de casa: confirma que é a câmera antes de usar o
        // gateway como endereço dela
        val w = Watch()
        watch = w
        cm.requestNetwork(wifi().build(), w)
        // saiu do app e voltou logo: continua na câmera
        joined?.let { n -> Thread { val ip = gatewayOf(n); handler.post { if (watch === w && joined == n) found(n, ip) } }.start() }
        handler.postDelayed(enter, FIRST_MS)
    }

    fun stop() {
        watch?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        watch = null
        // na volta o aparelho pode estar em outro Wi-Fi: o que se sabia não vale mais
        leave()
        other = null
        handler.removeCallbacks(enter)
        // um pouco depois: o último pedido à câmera (voltar para a lente escolhida) ainda sai por esta rede
        if (own != null) handler.postDelayed(release, RELEASE_MS)
    }

    /** Entra no Wi-Fi da câmera agora, a pedido da pessoa; false = o Wi-Fi do aparelho está desligado. */
    fun join(): Boolean {
        if (!wifiOn()) return false
        paused = false
        failures = 0
        ask()
        return true
    }

    /** Solta a câmera para o aparelho usar a internet. Volta com [join] ou ao abrir o app de novo. */
    fun pause() {
        paused = true
        val connected = network != null
        drop()
        if (connected) lost()
    }

    /** O que está em [saved] mudou: entra sozinho, ou para de esperar a câmera. */
    fun refresh() {
        if (joined == null) drop()
        enterAlone()
    }

    // ---------------------------------------------------------------- o que o Android avisa

    /** Qualquer Wi-Fi em que o aparelho entrar. */
    private inner class Watch : ConnectivityManager.NetworkCallback() {
        /** Redes que ainda não se sabe se são a câmera. */
        val checking = AtomicInteger()

        override fun onAvailable(network: Network) {
            checking.incrementAndGet()
            Thread {
                val gateway = gatewayOf(network)
                val camera = source.manual || (gateway != null && isCamera(network, gateway))
                handler.post {
                    checking.decrementAndGet()
                    if (watch === this) { if (camera) found(network, gateway) else other(network) }
                }
            }.start()
        }

        override fun onLost(network: Network) {
            handler.post {
                if (watch !== this) return@post
                if (network == other) other = null
                if (network == this@CameraWifi.network) lost()
            }
        }
    }

    /** A rede pedida pelo app: é a câmera, não precisa conferir. */
    private inner class Own : ConnectivityManager.NetworkCallback {
        constructor() : super()
        @RequiresApi(31) constructor(flags: Int) : super(flags)

        override fun onAvailable(network: Network) {
            Thread {
                val gateway = gatewayOf(network)
                handler.post {
                    if (own !== this) return@post
                    joined = network
                    worked = true
                    saved.approved = true
                    if (watch != null) found(network, gateway)
                }
                if (gateway != null && saved.name.isBlank()) nameOf(network, gateway)?.let { handler.post { if (own === this) learn(it) } }
            }.start()
        }

        /** Com a permissão de localização o Android diz o nome da rede; sem ela, a câmera é que diz (acima). */
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (Build.VERSION.SDK_INT < 29) return
            val info = caps.transportInfo as? WifiInfo ?: return
            handler.post { if (own === this) learn(info.ssid.orEmpty().trim('"')) }
        }

        override fun onLost(network: Network) {
            handler.post { if (own === this && network == joined) { if (network == this@CameraWifi.network) lost() else drop() } }
        }

        override fun onUnavailable() {
            handler.post { if (own === this) refused() }
        }
    }

    private fun found(n: Network, gateway: String?) {
        if (n == network) return // os dois avisos chegam para a mesma rede
        network = n
        failures = 0
        cm.bindProcessToNetwork(n)
        source.detectedIp = gateway
        // entrou pelas configurações do Android: o pedido do app, ainda à espera, derrubaria esta conexão para refazê-la
        handler.postDelayed({ if (network == n && joined == null) drop() }, SETTLE_MS)
        onCamera()
    }

    private fun other(n: Network) {
        if (source.phoneCam) return // teste com a câmera do celular: não há Wi-Fi da câmera a procurar
        other = n
        if (network != null) return // a câmera continua conectada (ou é ela mesma, que demorou a responder)
        onOther()
        enter.run()
    }

    private fun lost() {
        if (joined == network) drop() // este pedido não volta sozinho: o próximo é novo
        leave()
        onLost()
        handler.postDelayed(enter, BACK_MS)
    }

    private fun leave() {
        network = null
        cm.bindProcessToNetwork(null)
    }

    // ---------------------------------------------------------------- o pedido do app

    /** Pede a câmera sem ninguém tocar em nada, se pode e se ainda não está nela. */
    private val enter = Runnable { enterAlone() }

    private fun enterAlone() {
        handler.removeCallbacks(enter)
        val w = watch ?: return
        if (!automatic || network != null || own != null) return
        if (w.checking.get() > 0 || !wifiOn()) handler.postDelayed(enter, BACK_MS) else ask()
    }

    private fun ask() {
        drop()
        if (Build.VERSION.SDK_INT < 29) return
        val cb = if (Build.VERSION.SDK_INT >= 31 && saved.name.isBlank()) Own(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO) else Own()
        own = cb
        askedAt = SystemClock.elapsedRealtime()
        try {
            cm.requestNetwork(request(saved.name, saved.password), cb)
        } catch (e: RuntimeException) {
            Log.w("DashLive", "o Android não aceitou o pedido de Wi-Fi: ${e.message}")
            refused()
        }
    }

    private fun refused() {
        drop()
        failures++
        // recusado na hora = o Android nem tentou (Wi-Fi desligando, app ainda abrindo): não diz nada da senha
        val tried = SystemClock.elapsedRealtime() - askedAt > INSTANT_MS
        if (tried && !worked) {
            saved.approved = false // ou a senha está errada, ou ele voltou a perguntar: não insiste sozinho
            if (saved.name.startsWith(SavedWifi.PREFIX)) saved.name = "" // procura de novo entre as 70mai
        }
        if (automatic) handler.postDelayed(enter, RETRY_MS) else onRefused()
    }

    private fun learn(name: String) {
        if (saved.name.isBlank() && name.startsWith(SavedWifi.PREFIX)) saved.name = name
    }

    private val release = Runnable { drop() }

    /** Desfaz o pedido; se foi ele que entrou na câmera, o aparelho sai dela. */
    private fun drop() {
        own?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        own = null
        if (joined != null && joined == network) leave()
        joined = null
    }

    /** A câmera é o roteador da própria rede Wi-Fi: seu IP é o gateway. */
    private fun gatewayOf(n: Network): String? {
        repeat(5) { i ->
            addressOf(n)?.let { return it }
            if (i < 4) Thread.sleep(200) // logo que entra, o Android às vezes ainda não tem o endereço
        }
        return null
    }

    private fun addressOf(n: Network): String? {
        val lp = cm.getLinkProperties(n) ?: return null
        lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
            ?.gateway?.hostAddress?.let { if (it != "0.0.0.0") return it }
        if (Build.VERSION.SDK_INT >= 30) lp.dhcpServerAddress?.hostAddress?.let { return it }
        return null
    }

    companion object {
        /** O Android deixa um app entrar num Wi-Fi sem passar pelas configurações. */
        val CAN_JOIN = Build.VERSION.SDK_INT >= 29

        /** Ao abrir o app, tempo para descobrir se o aparelho já está na câmera. */
        private const val FIRST_MS = 2500L
        private const val BACK_MS = 3000L
        private const val RETRY_MS = 15_000L
        private const val SETTLE_MS = 1500L
        private const val RELEASE_MS = 5000L
        private const val INSTANT_MS = 1000L
        private const val MAX_FAILURES = 5

        private fun wifi() = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)

        /** O pedido da rede [name] (vazio = qualquer 70mai: o Android mostra a lista). */
        @RequiresApi(29)
        fun request(name: String, password: String): NetworkRequest = wifi().setNetworkSpecifier(
            WifiNetworkSpecifier.Builder().apply {
                if (name.isBlank()) setSsidPattern(PatternMatcher(SavedWifi.PREFIX, PatternMatcher.PATTERN_PREFIX)) else setSsid(name)
                setWpa2Passphrase(password)
            }.build()
        ).build()
    }
}
