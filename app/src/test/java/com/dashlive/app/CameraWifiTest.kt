package com.dashlive.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.Handler
import android.os.Looper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import java.net.Inet4Address
import java.net.InetAddress

/** O Wi-Fi da câmera e o de casa, sem nenhum dos dois: quem é a câmera é decidido pelo endereço do gateway. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CameraWifiTest {
    private val app = RuntimeEnvironment.getApplication()
    private val cm = app.getSystemService(ConnectivityManager::class.java)
    private val source = CameraSource(app.getSharedPreferences("dashlive", Context.MODE_PRIVATE))
    private val events = ArrayList<String>()
    private val camera = network(1, "192.168.0.1")
    private val home = network(2, "192.168.5.1")
    private lateinit var wifi: CameraWifi

    @Before fun start() {
        wifi = CameraWifi(
            cm, Handler(Looper.getMainLooper()), source,
            onCamera = { events += "câmera" }, onOther = { events += "outro" }, onLost = { events += "caiu" },
            isCamera = { _, gateway -> gateway == "192.168.0.1" },
        )
        wifi.start()
    }

    @After fun stop() = wifi.stop()

    private fun network(id: Int, gateway: String): Network = ShadowNetwork.newInstance(id).also {
        shadowOf(cm).setLinkProperties(it, LinkProperties().apply { dhcpServerAddress = InetAddress.getByName(gateway) as Inet4Address })
    }

    private fun callback() = shadowOf(cm).networkCallbacks.single()

    /** O Android avisa que entrou em [n]; espera o app descobrir se é a câmera. */
    private fun enter(n: Network, expected: String) {
        val before = events.size
        callback().onAvailable(n)
        val end = System.nanoTime() + 3_000_000_000
        while (events.size == before && System.nanoTime() < end) { Thread.sleep(5); shadowOf(Looper.getMainLooper()).idle() }
        assertEquals(expected, events.last())
    }

    private fun leave(n: Network) { callback().onLost(n); shadowOf(Looper.getMainLooper()).idle() }

    @Test fun prendeOAppNaCameraEUsaOEnderecoDela() {
        enter(camera, "câmera")
        assertEquals(camera, cm.boundNetworkForProcess)
        assertEquals(camera, wifi.network)
        assertEquals("192.168.0.1", source.address)
    }

    @Test fun noWifiDeCasaAvisaENaoPrendeOApp() {
        enter(home, "outro")
        assertTrue(wifi.elsewhere)
        assertNull(cm.boundNetworkForProcess)
        enter(camera, "câmera")
        assertFalse(wifi.elsewhere)
    }

    @Test fun outroWifiNaoDerrubaACameraConectada() {
        enter(camera, "câmera")
        callback().onAvailable(home)
        Thread.sleep(50); shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("câmera"), events)
        assertEquals(camera, cm.boundNetworkForProcess)
    }

    @Test fun aCameraDesligouEOTabletFoiParaOWifiDeCasa() {
        enter(camera, "câmera")
        leave(camera)
        assertEquals("caiu", events.last())
        assertNull(cm.boundNetworkForProcess)
        enter(home, "outro")
    }

    /** Sair do app na câmera, desligar o carro e abrir o app em casa: tem que avisar que não é a câmera. */
    @Test fun saiuDoAppNaCameraEVoltouEmCasa() {
        enter(camera, "câmera")
        wifi.stop()
        assertNull(cm.boundNetworkForProcess)
        wifi.start()
        enter(home, "outro")
        assertTrue(wifi.elsewhere)
    }

    @Test fun enderecoDigitadoAMaoNaoDependeDeReconhecerACamera() {
        source.ip = "10.0.0.7"
        enter(home, "câmera")
        assertEquals("10.0.0.7", source.address)
    }
}
