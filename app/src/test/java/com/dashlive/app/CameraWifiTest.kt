package com.dashlive.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.ConnectivityManager.NetworkCallback
import android.net.LinkProperties
import android.net.Network
import android.net.wifi.WifiNetworkSpecifier
import android.os.Handler
import android.os.Looper
import android.os.PatternMatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
import java.util.concurrent.TimeUnit

/** O Wi-Fi da câmera e o de casa, sem nenhum dos dois: quem é a câmera é decidido pelo endereço do gateway. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CameraWifiTest {
    private val app = RuntimeEnvironment.getApplication()
    private val cm = app.getSystemService(ConnectivityManager::class.java)
    private val source = CameraSource(app.getSharedPreferences("dashlive", Context.MODE_PRIVATE))
    private val saved = SavedWifi(app)
    private val events = ArrayList<String>()
    private val camera = network(1, "192.168.0.1")
    private val home = network(2, "192.168.5.1")
    private var radioOn = true
    private var slow = false
    private lateinit var wifi: CameraWifi

    @Before fun start() {
        wifi = CameraWifi(
            cm, Handler(Looper.getMainLooper()), source, saved, wifiOn = { radioOn },
            onCamera = { events += "câmera" }, onOther = { events += "outro" }, onLost = { events += "caiu" }, onRefused = { events += "recusado" },
            isCamera = { _, gateway -> gateway == "192.168.0.1" && !slow }, nameOf = { _, _ -> "70mai_A200_1234" },
        )
        wifi.start()
    }

    @After fun stop() = wifi.stop()

    private fun network(id: Int, gateway: String): Network = ShadowNetwork.newInstance(id).also {
        shadowOf(cm).setLinkProperties(it, LinkProperties().apply { dhcpServerAddress = InetAddress.getByName(gateway) as Inet4Address })
    }

    private fun callback(type: String): NetworkCallback? = shadowOf(cm).networkCallbacks.singleOrNull { it.javaClass.simpleName == type }
    /** O pedido genérico (qualquer Wi-Fi) e o do próprio app (só a câmera). */
    private val watch get() = callback("Watch")!!
    private val own get() = callback("Own")

    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    /** O Android avisa que entrou em [n]; espera o app descobrir se é a câmera. */
    private fun enter(n: Network, expected: String, by: NetworkCallback = watch) {
        val before = events.size
        by.onAvailable(n)
        val end = System.nanoTime() + 3_000_000_000
        while (events.size == before && System.nanoTime() < end) { Thread.sleep(5); shadowOf(Looper.getMainLooper()).idle() }
        assertEquals(expected, events.last())
    }

    private fun leave(n: Network, by: NetworkCallback = watch) { by.onLost(n); shadowOf(Looper.getMainLooper()).idle() }
    private fun refuse() { own!!.onUnavailable(); shadowOf(Looper.getMainLooper()).idle() }

    /** A câmera já foi aprovada numa viagem anterior. */
    private fun known() { saved.name = "70mai_A200_1234"; saved.password = "12345678"; saved.approved = true }

    // ---------------------------------------------------------------- o aparelho entra pelas configurações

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
        watch.onAvailable(home)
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

    // ---------------------------------------------------------------- o app pede a câmera

    @Test fun semSenhaGuardadaNaoPedeNada() {
        enter(home, "outro")
        advance(60_000)
        assertFalse(wifi.automatic)
        assertNull(own)
    }

    @Test fun naPrimeiraVezQualquer70maiServeEOAppGuardaONome() {
        enter(home, "outro")
        saved.password = "12345678"
        assertTrue(wifi.join())
        enter(camera, "câmera", own!!)
        assertEquals(camera, cm.boundNetworkForProcess)
        assertTrue(wifi.holding)
        val end = System.nanoTime() + 2_000_000_000
        while (saved.name.isBlank() && System.nanoTime() < end) { Thread.sleep(5); shadowOf(Looper.getMainLooper()).idle() }
        assertEquals("70mai_A200_1234", saved.name)
        assertTrue(saved.approved)
    }

    @Test fun oPedidoLevaONomeEASenha() {
        fun expected(b: WifiNetworkSpecifier.Builder.() -> Unit) = WifiNetworkSpecifier.Builder().apply(b).setWpa2Passphrase("12345678").build()
        assertEquals(expected { setSsidPattern(PatternMatcher("70mai", PatternMatcher.PATTERN_PREFIX)) }, CameraWifi.request("", "12345678").networkSpecifier)
        assertEquals(expected { setSsid("70mai_A200_1234") }, CameraWifi.request("70mai_A200_1234", "12345678").networkSpecifier)
    }

    /** O caso da garagem: o Wi-Fi de casa tem internet e o Android nunca trocaria pela câmera. */
    @Test fun emCasaComACameraConhecidaPedeEntradaSozinho() {
        known()
        enter(home, "outro")
        assertNotNull(own)
        enter(camera, "câmera", own!!)
        assertFalse(wifi.elsewhere)
        // o aviso geral chega para a mesma rede: não recomeça o vídeo
        watch.onAvailable(camera)
        Thread.sleep(50); advance(2000)
        assertEquals(listOf("outro", "câmera"), events)
        assertTrue(wifi.holding)
    }

    @Test fun semNenhumWifiTambemPede() {
        known()
        advance(2000)
        assertNull(own)
        advance(1000)
        assertNotNull(own)
    }

    @Test fun aCameraDesligouEVoltouSemNinguemTocarEmNada() {
        known()
        enter(home, "outro")
        val first = own!!
        enter(camera, "câmera", first)
        leave(camera, first)
        assertEquals("caiu", events.last())
        assertTrue("o outro Wi-Fi continua lá", wifi.elsewhere)
        assertNull("o pedido antigo não volta sozinho", own)
        advance(4000)
        assertNotNull(own)
        enter(network(3, "192.168.0.1"), "câmera", own!!)
    }

    @Test fun jaNaCameraPelasConfiguracoesNaoMexeNela() {
        known()
        enter(camera, "câmera")
        advance(60_000)
        assertNull(own)
    }

    /** O pedido à espera derrubaria a conexão que o Android acabou de fazer, só para refazê-la. */
    @Test fun entrouPelasConfiguracoesEnquantoOAppEsperava() {
        known()
        advance(3000)
        assertNotNull(own)
        enter(camera, "câmera")
        advance(2000)
        assertNull(own)
        assertEquals(camera, wifi.network)
    }

    @Test fun oPedidoTrocouAConexaoDoAndroidPelaDoApp() {
        known()
        advance(3000)
        val mine = own!!
        enter(camera, "câmera")
        leave(camera) // o Android derruba a dele para fazer a do app
        assertSame(mine, own)
        enter(network(3, "192.168.0.1"), "câmera", mine)
        advance(10_000)
        assertTrue(wifi.holding)
    }

    @Test fun cameraDemorandoAResponderNaoDerrubaAConexaoDoApp() {
        known()
        slow = true
        advance(3000)
        enter(camera, "câmera", own!!)
        watch.onAvailable(camera)
        Thread.sleep(50); advance(5000)
        assertEquals(listOf("câmera"), events)
        assertEquals(camera, cm.boundNetworkForProcess)
    }

    // ---------------------------------------------------------------- recusas

    @Test fun cancelouAPerguntaDoAndroidNaoInsiste() {
        known()
        enter(home, "outro")
        advance(4000)
        refuse()
        assertEquals("recusado", events.last())
        assertFalse(wifi.automatic)
        assertEquals("procura de novo entre todas as 70mai", "", saved.name)
        assertEquals("12345678", saved.password)
        wifi.stop(); wifi.start()
        advance(60_000)
        assertNull(own)
    }

    /** O nome digitado pela pessoa (Wi-Fi da câmera renomeado) não se perde numa recusa. */
    @Test fun cancelouComUmNomeProprio() {
        known()
        saved.name = "Camera do Ka"
        enter(home, "outro")
        advance(4000)
        refuse()
        assertEquals("Camera do Ka", saved.name)
        assertFalse(wifi.automatic)
        assertTrue(wifi.join())
        enter(camera, "câmera", own!!)
        assertTrue(wifi.automatic)
    }

    @Test fun recusadoNaHoraTentaDeNovo() {
        known()
        enter(home, "outro")
        refuse()
        assertTrue(wifi.automatic)
        assertEquals("outro", events.last())
        advance(16_000)
        assertNotNull(own)
    }

    @Test fun depoisDeTerEntradoInsisteAteCincoVezes() {
        known()
        enter(home, "outro")
        enter(camera, "câmera", own!!)
        leave(camera, own!!)
        repeat(5) {
            assertEquals("caiu", events.last())
            advance(16_000)
            refuse()
        }
        assertEquals("recusado", events.last())
        advance(60_000)
        assertNull(own)
        assertTrue("a aprovação continua: o toque entra sem perguntar", saved.approved)
    }

    // ---------------------------------------------------------------- sair, voltar e usar a internet

    @Test fun sairDoAppSoltaACameraPoucoDepois() {
        known()
        advance(3000)
        enter(camera, "câmera", own!!)
        wifi.stop()
        assertNull(cm.boundNetworkForProcess)
        advance(3000)
        assertNotNull("o último pedido de lente ainda sai por ela", own)
        advance(3000)
        assertNull(own)
    }

    @Test fun sairEVoltarLogoContinuaNaCamera() {
        known()
        advance(3000)
        val mine = own!!
        enter(camera, "câmera", mine)
        wifi.stop()
        advance(2000)
        wifi.start()
        val end = System.nanoTime() + 2_000_000_000
        while (events.size < 2 && System.nanoTime() < end) { Thread.sleep(5); shadowOf(Looper.getMainLooper()).idle() }
        assertEquals(listOf("câmera", "câmera"), events)
        advance(30_000)
        assertSame(mine, own)
        assertEquals(camera, cm.boundNetworkForProcess)
    }

    @Test fun emPausaSoltaACameraENaoVoltaSozinho() {
        known()
        enter(home, "outro")
        enter(camera, "câmera", own!!)
        wifi.pause()
        assertEquals("caiu", events.last())
        assertNull(own)
        assertNull(cm.boundNetworkForProcess)
        enter(network(4, "192.168.5.1"), "outro")
        advance(60_000)
        assertNull(own)
        assertTrue(wifi.join())
        enter(network(5, "192.168.0.1"), "câmera", own!!)
    }

    @Test fun comOWifiDesligadoEsperaLigar() {
        known()
        radioOn = false
        advance(10_000)
        assertNull(own)
        assertFalse(wifi.join())
        radioOn = true
        advance(4000)
        assertNotNull(own)
    }

    @Test fun desligarAEntradaAutomaticaParaDeEsperar() {
        known()
        enter(home, "outro")
        assertNotNull(own)
        saved.auto = false
        wifi.refresh()
        assertNull(own)
        saved.auto = true
        wifi.refresh()
        assertNotNull(own)
    }

    /** Até o Android 12 ele pergunta todas as vezes: a caixa apareceria sozinha, em casa, a cada abertura. */
    @Config(sdk = [32])
    @Test fun antesDoAndroid13SoEntraComOToque() {
        known()
        enter(home, "outro")
        advance(60_000)
        assertNull(own)
        assertTrue(wifi.join())
        enter(camera, "câmera", own!!)
    }

    @Test fun comACameraDoCelularNaoProcuraADoCarro() {
        known()
        source.phoneCam = true
        advance(60_000)
        assertNull(own)
    }

    // ---------------------------------------------------------------- senha e nome

    @Test fun senhaQueOAndroidNaoAceitaria() {
        assertNotNull(SavedWifi.problem("1234567"))
        assertNotNull(SavedWifi.problem("senhação"))
        assertNotNull(SavedWifi.problem("x".repeat(64)))
        assertNull(SavedWifi.problem("12345678"))
    }

    @Test fun nomeDaRedeNaRespostaDaCamera() {
        assertEquals("70mai_A200_1234", CameraApi.wifiNameIn("""{"ResultCode":"0","Result":{"wifissid":"70mai_A200_1234","wifikey":"12345678"}}"""))
        assertEquals("70mai_A200_1234", CameraApi.wifiNameIn("""var wifissid="70mai_A200_1234"; var wifikey="12345678";"""))
        assertNull(CameraApi.wifiNameIn("""{"ResultCode":"-5555"}"""))
    }

    @Test fun esquecerApagaTudo() {
        known()
        saved.auto = false
        saved.forget()
        assertEquals("", saved.name + saved.password)
        assertTrue(saved.auto)
        assertFalse(saved.approved)
    }
}
