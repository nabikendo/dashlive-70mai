package com.dashlive.app

import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.res.Configuration
import android.graphics.Rect
import android.util.Rational
import android.view.Display
import android.view.View
import android.widget.TextView
import com.dashlive.app.adas.AdasState
import com.dashlive.app.adas.FcwLevel
import com.dashlive.app.adas.FcwResult
import com.dashlive.app.adas.LdwResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDisplayManager
import org.robolectric.util.ReflectionHelpers

/** A câmera numa janela pequena por cima de outro app: o que some, o que continua e a volta. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = TABLET)
class FloatingWindowTest {
    private val app = RuntimeEnvironment.getApplication()

    private val MainScreen.params: PictureInPictureParams? get() = shadowOf(activity).pictureInPictureParams
    private fun MainScreen.shown(id: Int) = activity.findViewById<View>(id).isShown

    /** O Android encolhe a tela do app para o tamanho da janela, ou devolve a tela inteira. */
    private fun MainScreen.resize(qualifiers: String) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        controller.configurationChange(Configuration(app.resources.configuration))
    }

    /** Na ordem do Android: só pausa (o onStop não vem), avisa que virou janela e depois muda o tamanho. */
    private fun MainScreen.toWindow(size: String = WINDOW) {
        assertTrue("o app não pediu a janela", activity.isInPictureInPictureMode)
        controller.pause()
        activity.onPictureInPictureModeChanged(true, app.resources.configuration)
        resize(size)
        advance(200)
    }

    private fun MainScreen.leaveWindow() {
        ReflectionHelpers.setField(shadowOf(activity), "isInPictureInPictureMode", false)
        activity.onPictureInPictureModeChanged(false, app.resources.configuration)
    }

    /** A pessoa tocou em "abrir" na janela. */
    private fun MainScreen.toFull() {
        leaveWindow()
        resize(TABLET)
        controller.resume()
        advance(200)
    }

    private val around = listOf(R.id.dock, R.id.sidePanel, R.id.mainLabel, R.id.livePill, R.id.btnExitFs, R.id.roadView, R.id.road3d)

    @Test fun soFicamOVideoEOsAvisosEAVoltaDevolveATela() {
        FakeStream().use { stream ->
            val s = MainScreen(prefs = mapOf("custom" to stream.url, "adas_enabled" to true))
            s.attachVideo(stream)
            s.watch(stream, 2)
            assertTrue(s.until { s.activity.video.live })
            val before = around.map { s.shown(it) }
            assertTrue("a Estrada devia estar aberta", s.shown(R.id.roadView))
            s.tap(R.id.btnFloat)
            assertEquals(Rational(1777, 1000), s.params!!.aspectRatio)
            s.toWindow()
            for (id in around) assertFalse(app.resources.getResourceEntryName(id), s.shown(id))
            assertTrue(s.shown(R.id.textureView))
            assertTrue("os avisos somem na janela", s.shown(R.id.adasOverlay))
            assertFalse("sobrou texto por cima do vídeo", s.shown(R.id.overlay))
            // o vídeo continua chegando e sendo guardado
            s.watch(stream, 2)
            assertTrue(s.activity.video.live)
            s.toFull()
            assertEquals(before, around.map { s.shown(it) })
            s.close()
        }
    }

    @Test fun oBotaoDaJanelaSalvaOsUltimos30Segundos() {
        val gallery = FakeGallery.install()
        FakeStream().use { stream ->
            val s = MainScreen(prefs = mapOf("custom" to stream.url, "startRoad" to false))
            s.attachVideo(stream)
            s.watch(stream, 5)
            s.tap(R.id.btnFloat)
            s.toWindow()
            val action = s.params!!.actions.single()
            assertEquals("Salvar 30 s", action.title)
            action.actionIntent.send()
            assertTrue(s.until { gallery.ready.size == 1 })
            // fora da janela o botão não existe, e o app já não escuta
            s.toFull()
            action.actionIntent.send()
            s.advance(500)
            assertFalse(s.until(500) { gallery.ready.size > 1 })
            s.close()
        }
    }

    @Test fun aEstradaContinuaPorTras() {
        val s = MainScreen(demo = true, prefs = mapOf("adas_enabled" to true))
        assertTrue(s.until { s.road.objects > 0 })
        s.tap(R.id.btnFloat)
        s.toWindow()
        // o aviso de colisão da demonstração continua chegando com a cena escondida
        s.overlay.show(AdasState.NONE)
        assertTrue("os avisos pararam na janela", s.until { s.overlay.state.fcw.level != FcwLevel.NONE })
        assertFalse(s.shown(R.id.roadView))
        s.toFull()
        assertTrue(s.shown(R.id.roadView))
        s.close()
    }

    @Test fun avisoCabeNaJanelaEmQualquerTamanho() {
        val s = MainScreen(prefs = mapOf("adas_enabled" to true))
        s.tap(R.id.btnFloat)
        for ((size, name) in listOf("w200dp-h112dp" to "janela_pequena", "w384dp-h216dp" to "janela_media", "w560dp-h315dp" to "janela_grande")) {
            s.toWindow("pt-rBR-$size-land-288dpi")
            s.overlay.show(AdasState(FcwResult(FcwLevel.CRITICAL, null, null), LdwResult.NONE))
            s.save(name)
            val r = s.overlay.bannerRect
            assertFalse(name, r.isEmpty)
            assertTrue("$name: $r em ${s.overlay.width}x${s.overlay.height}", r.left >= 0 && r.top >= 0 && r.right <= s.overlay.width && r.bottom <= s.overlay.height * 0.6f)
            s.overlay.show(AdasState.NONE)
            s.overlay.notice = Notice(Notice.Kind.CURVE_RIGHT, "Curva fechada à direita", "em 120 m • reduza", urgent = true)
            s.save("${name}_rua")
            assertTrue("$name rua", r.left >= 0 && r.right <= s.overlay.width && r.bottom <= s.overlay.height * 0.6f)
            s.overlay.notice = null
        }
        s.close()
    }

    @Test fun semCameraAJanelaDizOQueHa() {
        val s = MainScreen()
        s.tap(R.id.btnFloat)
        s.toWindow()
        val overlay = s.activity.findViewById<TextView>(R.id.overlay)
        assertTrue(overlay.isShown)
        assertEquals("na janela o toque é do Android, não há o que tocar", "Procurando a câmera", overlay.text.toString())
        assertEquals(1, overlay.lineCount)
        s.save("janela_sem_camera")
        s.toFull()
        assertFalse("na Estrada do tablet o estado fica no cartão", overlay.isShown)
        s.tap(R.id.btnRoad)
        assertTrue(overlay.isShown)
        assertEquals("Procurando a câmera\nToque aqui para entrar no Wi-Fi dela", overlay.text.toString())
        s.close()
    }

    @Test fun soAbreSozinhaSeAPessoaLigouEHaVideo() {
        FakeStream().use { stream ->
            val s = MainScreen(prefs = mapOf("custom" to stream.url, "startRoad" to false))
            fun auto() = ReflectionHelpers.callInstanceMethod<Boolean>(s.params!!, "isAutoEnterEnabled")
            s.attachVideo(stream)
            s.watch(stream, 2)
            assertTrue(s.until { s.activity.video.live })
            s.activity.floating.update()
            assertFalse("desligado, não abre sozinha", auto())
            s.activity.getSharedPreferences("dashlive", 0).edit().putBoolean(FloatingWindow.ON_LEAVE, true).commit()
            s.activity.onLookChanged()
            assertTrue(auto())
            stream.drop() // a câmera desligou: não há o que mostrar
            assertTrue(s.until { !auto() })
            s.close()
        }
    }

    @Test fun peloBotaoCameras() {
        val s = MainScreen()
        s.tap(R.id.btnChannel)
        s.press(AlertDialog.BUTTON_NEUTRAL)
        assertTrue(s.activity.isInPictureInPictureMode)
        s.close()
    }

    @Test fun aparelhoSemJanelaNaoMostraOBotao() {
        val s = MainScreen(window = false)
        assertFalse(s.shown(R.id.btnFloat))
        s.tap(R.id.btnChannel)
        assertNotNull(s.dialog)
        assertEquals("", (s.dialog as androidx.appcompat.app.AlertDialog).getButton(AlertDialog.BUTTON_NEUTRAL)?.text?.toString().orEmpty())
        s.close()
    }

    // ---- no Android 17 a janela pode abrir fora da tela (o app deitado e a tela inicial em pé)

    private val inside = Rect(241, 711, 518, 867) to Rect(0, 0, 540, 1170)
    private val outside = Rect(871, 711, 1148, 867) to Rect(0, 0, 540, 1170)
    /** Encostada na borda da tela deitada: só uma tira aparece. */
    private val tucked = Rect(1125, 362, 1402, 518) to Rect(0, 0, 1170, 540)
    private val MainScreen.ratio: Rational get() = params!!.aspectRatio!!
    private val Rational.more get() = Rational(1778, 1000).also { assertEquals(Rational(1777, 1000), this) }

    /** A janela aberta, com a proporção que o app pediu. */
    private fun MainScreen.open(place: Pair<Rect, Rect>): Rational {
        tap(R.id.btnFloat)
        val asked = ratio
        activity.floating.place = { place }
        toWindow()
        return asked
    }

    /** A tela gira com a janela aberta. */
    private fun MainScreen.turn(place: Pair<Rect, Rect>, side: String) {
        activity.floating.place = { place }
        resize(WINDOW.replace("land", side))
        advance(4000)
    }

    @Test fun janelaForaDaTelaVolta() {
        val s = MainScreen()
        val asked = s.open(outside)
        val hint = ReflectionHelpers.callInstanceMethod<Rect>(s.params!!, "getSourceRectHint")
        s.advance(600)
        // um milésimo a mais faz o Android refazer a conta do lugar; o resto do pedido é o mesmo
        assertEquals(asked.more, s.ratio)
        assertEquals("Salvar 30 s", s.params!!.actions.single().title)
        assertEquals(hint, ReflectionHelpers.callInstanceMethod<Rect>(s.params!!, "getSourceRectHint"))
        s.activity.floating.place = { inside }
        s.advance(5000)
        assertEquals("mexeu na janela que já estava no lugar", asked.more, s.ratio)
        s.toFull()
        s.tap(R.id.btnFloat)
        assertEquals("a próxima janela começa do zero", asked, s.ratio)
        s.close()
    }

    @Test fun tentaDeNovoSeElaContinuarFora() {
        val s = MainScreen()
        val asked = s.open(outside)
        val seen = mutableListOf(s.ratio)
        repeat(60) { s.advance(100); if (s.ratio != seen.last()) seen += s.ratio }
        // três vezes, sempre com uma proporção diferente da anterior (a igual o Android ignora), e para
        assertEquals(listOf(asked, asked.more, asked, asked.more), seen)
        s.close()
    }

    @Test fun janelaNaTelaFicaOndeEsta() {
        val s = MainScreen()
        val asked = s.open(inside)
        s.advance(5000)
        assertEquals(asked, s.ratio)
        // a pessoa a encostou na borda e girou o aparelho: é onde ela quer
        s.turn(tucked, "port")
        assertEquals(asked, s.ratio)
        s.close()
    }

    /** Depois de abrir fora da tela, o Android passa a guardar a janela na borda a cada giro: o Waze deitado, por exemplo. */
    @Test fun depoisDoDefeitoVoltaTambemQuandoATelaGira() {
        val s = MainScreen()
        val asked = s.open(outside)
        s.advance(600)
        s.activity.floating.place = { inside }
        s.advance(5000)
        assertEquals(asked.more, s.ratio)
        s.turn(tucked, "port")
        assertEquals("ficou só uma tira na borda", asked, s.ratio)
        // a taxa da tela muda, mas ela não gira: nada a fazer
        s.activity.floating.place = { inside }
        s.advance(5000)
        s.activity.floating.place = { tucked }
        ShadowDisplayManager.changeDisplay(Display.DEFAULT_DISPLAY, "+h140dp")
        s.advance(5000)
        assertEquals(asked, s.ratio)
        s.close()
    }

    @Test fun quantoDaJanelaFicaEscondido() {
        val screen = Rect(0, 0, 540, 1170)
        assertEquals(0f, FloatingWindow.hidden(inside.first, screen), 0.001f)
        assertEquals(1f, FloatingWindow.hidden(outside.first, screen), 0.001f)
        assertEquals(0.5f, FloatingWindow.hidden(Rect(440, 0, 640, 100), screen), 0.001f)
        assertEquals(0.84f, FloatingWindow.hidden(tucked.first, tucked.second), 0.01f)
        assertEquals("ainda sem tamanho", 0f, FloatingWindow.hidden(Rect(), screen), 0f)
    }

    /** À noite, na Estrada, a tela baixa; na janela isso escureceria também o Waze. */
    @Test fun oBrilhoDaNoiteNaoEscureceOOutroApp() {
        val s = MainScreen(prefs = mapOf("roadDay" to "night"))
        fun brightness() = s.activity.window.attributes.screenBrightness
        assertEquals(0.2f, brightness(), 0.001f)
        s.tap(R.id.btnFloat)
        s.toWindow()
        assertTrue("${brightness()}", brightness() < 0)
        s.toFull()
        assertEquals(0.2f, brightness(), 0.001f)
        s.close()
    }

    /** Fechada no X, o Android manda a saída da janela e em seguida o onStop: a câmera é solta. */
    @Test fun fecharAJanelaParaOVideo() {
        FakeStream().use { stream ->
            val s = MainScreen(prefs = mapOf("custom" to stream.url, "startRoad" to false))
            s.attachVideo(stream)
            s.watch(stream, 2)
            s.tap(R.id.btnFloat)
            s.toWindow()
            s.leaveWindow()
            s.controller.stop()
            assertTrue(s.until { !s.activity.video.live })
            s.controller.start().resume()
            s.resize(TABLET)
            s.advance(200)
            assertTrue(s.shown(R.id.dock))
            s.close()
        }
    }

    companion object { private const val WINDOW = "pt-rBR-w240dp-h135dp-land-288dpi" }
}
