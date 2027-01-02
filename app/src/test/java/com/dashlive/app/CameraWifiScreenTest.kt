package com.dashlive.app

import android.app.AlertDialog
import android.net.ConnectivityManager
import android.net.ConnectivityManager.NetworkCallback
import android.net.Network
import android.net.NetworkCapabilities
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowToast

/** Entrar no Wi-Fi da câmera pela tela: o aviso que se toca, a caixa da senha e a pausa para usar a internet. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = TABLET)
class CameraWifiScreenTest {
    private val saved = SavedWifi(RuntimeEnvironment.getApplication())

    private val MainScreen.cm get() = activity.getSystemService(ConnectivityManager::class.java)
    private fun MainScreen.callback(type: String): NetworkCallback? = shadowOf(cm).networkCallbacks.singleOrNull { it.javaClass.simpleName == type }

    /** Entra numa rede; sem endereço de gateway, o app conclui que não é a câmera (a pedida por ele, não confere). */
    private fun MainScreen.enter(id: Int, by: String): Network {
        val n = ShadowNetwork.newInstance(id)
        val before = text(R.id.title)
        callback(by)!!.onAvailable(n)
        assertTrue("continua em '$before'", until { text(R.id.title) != before })
        return n
    }

    private fun known() { saved.name = "70mai_A200_1234"; saved.password = "12345678"; saved.approved = true }

    @Test fun naPrimeiraVezOToquePedeASenhaEEntra() {
        val s = MainScreen()
        assertEquals("Procurando a câmera", s.text(R.id.title))
        s.tap(R.id.statusCard)
        s.saveDialog("tablet_wifi")
        val (password, name) = s.views().filterIsInstance<EditText>()
        password.setText("1234")
        s.press(AlertDialog.BUTTON_POSITIVE)
        assertNotNull("a senha curta devia segurar a caixa", s.dialog)
        assertEquals("A senha do Wi-Fi tem de 8 a 63 caracteres", password.error)
        password.setText("12345678")
        s.press(AlertDialog.BUTTON_POSITIVE)
        assertNull(s.dialog)
        assertEquals("", name.text.toString())
        assertEquals("Entrando no Wi-Fi da câmera", s.text(R.id.title))
        s.enter(11, by = "Own")
        assertFalse("no vídeo o toque no cartão não faz nada", s.activity.findViewById<View>(R.id.statusCard).isClickable)
        assertEquals("12345678", saved.password)
        assertTrue(saved.approved)
        s.close()
    }

    @Test fun emCasaComACameraConhecidaEsperaPorEla() {
        known()
        val s = MainScreen()
        s.enter(12, by = "Watch")
        assertEquals("Esperando a câmera", s.text(R.id.title))
        assertEquals("O app entra sozinho quando ela ligar", s.text(R.id.subtitle))
        s.save("tablet_esperando_camera")
        s.enter(11, by = "Own")
        s.close()
    }

    @Test @Config(sdk = [34], qualifiers = PHONE) fun noCelular() {
        known()
        val s = MainScreen()
        s.enter(12, by = "Watch")
        s.save("celular_esperando_camera")
        s.tap(R.id.overlay)
        s.saveDialog("celular_wifi")
        s.close()
    }

    @Test fun desligarAEntradaAutomaticaEEsquecer() {
        known()
        val s = MainScreen()
        s.enter(12, by = "Watch")
        s.tap(R.id.statusCard)
        s.item<CheckBox>("Entrar sozinho").performClick()
        s.press(AlertDialog.BUTTON_NEGATIVE)
        assertFalse(saved.auto)
        assertNull("parou de esperar", s.callback("Own"))
        assertEquals("Toque aqui para entrar no Wi-Fi dela", s.text(R.id.subtitle))
        s.activity.showCameraWifi(); s.advance(200)
        s.item<Button>("Esquecer").performClick(); s.advance(200)
        assertNull(s.dialog)
        assertEquals("", saved.password)
        s.close()
    }

    @Test fun reconectarForaDaCameraLevaAoWifiDela() {
        val s = MainScreen()
        s.tap(R.id.btnReload)
        s.item<android.widget.TextView>("Senha do Wi-Fi")
        s.close()
    }

    @Test fun recusadoMostraOQueConferir() {
        known()
        val s = MainScreen()
        s.advance(3000)
        val own = s.callback("Own")!!
        s.advance(5000)
        own.onUnavailable(); s.advance(100)
        assertEquals("Não entrou no Wi-Fi da câmera", s.text(R.id.title))
        s.tap(R.id.statusCard)
        assertEquals("12345678", s.views().filterIsInstance<EditText>().first().text.toString())
        s.close()
    }

    /** Em casa com a câmera ligada o app segura o Wi-Fi dela: baixar um mapa precisa da internet. */
    @Test fun saiDaCameraParaBaixarEVoltaComOToque() {
        known()
        val s = MainScreen()
        s.advance(3000)
        s.enter(11, by = "Own")
        var retried = 0
        s.activity.noInternet { retried++ }; s.advance(200)
        s.press(AlertDialog.BUTTON_POSITIVE)
        assertEquals("Câmera em pausa", s.text(R.id.title))
        s.advance(2000)
        assertEquals("ainda sem internet", 0, retried)
        val home = s.enterHome()
        s.advance(1000)
        assertEquals(1, retried)
        assertNull("não volta para a câmera no meio do download", s.callback("Own"))
        s.tap(R.id.statusCard)
        assertNotNull("o toque volta para a câmera", s.callback("Own"))
        assertEquals("Esperando a câmera", s.text(R.id.title))
        assertTrue(home.networkHandle != 0L)
        s.close()
    }

    /** O Wi-Fi de casa volta, com internet. */
    private fun MainScreen.enterHome(): Network {
        val n = ShadowNetwork.newInstance(13)
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        @Suppress("DEPRECATION")
        shadowOf(cm).addNetwork(n, cm.activeNetworkInfo)
        shadowOf(cm).setNetworkCapabilities(n, caps)
        callback("Watch")!!.onAvailable(n)
        return n
    }

    @Test fun semInternetEForaDaCameraSoAvisa() {
        val s = MainScreen()
        s.activity.noInternet { throw AssertionError("não devia tentar") }; s.advance(200)
        assertNull(s.dialog)
        assertTrue(ShadowToast.getTextOfLatestToast().orEmpty().startsWith("Sem internet"))
        s.close()
    }
}
