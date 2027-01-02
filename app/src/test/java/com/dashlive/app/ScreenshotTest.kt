package com.dashlive.app

import android.view.View
import com.dashlive.app.adas.AdasState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Desenha as telas de verdade (tablet e celular) em PNG na pasta `app/build/telas`, com a cena de mentira do
 * `roadDemo`. A Action guarda as imagens como anexo: dá para ver a tela de cada PR sem o aparelho.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = TABLET)
class ScreenshotTest {

    /** [before] prepara a tela; [last] muda algo no instante da foto. */
    private fun shot(name: String, demo: Boolean = true, last: (MainScreen) -> Unit = {}, before: (MainScreen) -> Unit = {}) {
        val s = MainScreen(demo = demo, prefs = mapOf("adas_enabled" to true))
        before(s)
        s.advance(1500)
        if (demo) assertTrue("a cena ficou vazia", s.until { s.road.objects > 0 })
        last(s)
        val bmp = s.save(name)
        assertEquals(s.activity.window.decorView.width, bmp.width)
        s.close()
    }

    private fun overVideo(s: MainScreen) {
        s.road.style = RoadView.Style.VIDEO
        s.road.onStyleChange?.invoke(s.road.style)
    }

    @Test fun tabletCena() = shot("tablet_cena")
    @Test fun tabletSobreOVideo() = shot("tablet_sobre_o_video") { overVideo(it) }
    @Test fun tabletVideo() = shot("tablet_video", demo = false) { it.activity.findViewById<View>(R.id.btnRoad).performClick() }
    private val radar: (MainScreen) -> Unit = {
        it.road.apply { limitKmh = 60; overLimit = true; street = "Avenida Nove de Julho • 3 faixas"; ahead = "radar em 280 m • semáforo em 90 m" }
        it.overlay.show(AdasState.NONE)
        it.overlay.notice = Notice(Notice.Kind.RADAR, "Radar em 280 m", "Limite 60 km/h", urgent = true)
    }
    @Test fun tabletAviso() = shot("tablet_aviso", last = radar)
    @Test @Config(sdk = [34], qualifiers = PHONE) fun celularAviso() = shot("celular_aviso", last = radar)

    @Test fun tabletAjustes() {
        val s = MainScreen()
        s.activity.findViewById<View>(R.id.btnSettings).performClick(); s.advance(300)
        s.saveDialog("tablet_ajustes")
        s.close()
    }
    @Test @Config(sdk = [34], qualifiers = PHONE) fun celularCena() = shot("celular_cena")
    @Test @Config(sdk = [34], qualifiers = PHONE) fun celularSobreOVideo() = shot("celular_sobre_o_video") { overVideo(it) }
}
