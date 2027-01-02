package com.dashlive.app

import com.dashlive.app.adas.AdasOverlayView
import com.dashlive.app.adas.FcwLevel
import com.dashlive.app.adas.FcwResult
import com.dashlive.app.adas.FcwTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** O aviso de colisão na tela de verdade, com a cena de mentira (todo o caminho, menos o detector). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = TABLET)
class MainScreenAdasTest {
    private val MainScreen.overlay get() = activity.findViewById<AdasOverlayView>(R.id.adasOverlay)

    @Test fun roadAndWarningShowTheSameDistance() {
        val s = MainScreen(demo = true, prefs = mapOf("adas_enabled" to true, "roadStyle" to "video"))
        // o carro da frente fica a 10–18 m; a 62 km/h isso é perto demais
        assertTrue("o aviso não apareceu", s.until { s.overlay.state.fcw.level != FcwLevel.NONE })
        val seen = HashSet<Int>()
        repeat(25) {
            repeat(3) { s.advance(50); s.draw() } // a Estrada anda suave a cada desenho
            val r = s.overlay.state.fcw
            val id = r.target?.obj?.id ?: return@repeat
            val road = s.road.distanceOf(id)
            assertTrue("o objeto do aviso não está na Estrada", road != null)
            // o número da faixa é o da etiqueta da Estrada, e os dois são o que o rastreador mediu
            assertTrue(AdasOverlayView.message(r, road).second!!.contains(" a ${Math.round(road!!)} m"))
            assertEquals(r.target!!.obj.distanceM, road, 1.5f)
            seen += Math.round(road)
        }
        assertTrue("a distância devia mudar: $seen", seen.size > 2)
        s.close()
    }

    @Test fun bannerSaysWhatIsHappening() {
        fun say(level: FcwLevel, kind: Kind, left: Float?, close: Boolean = false, shown: Float? = null) =
            AdasOverlayView.message(
                FcwResult(level, FcwTarget(Tracked(1, kind, 0f, 0f, 0.1f, 0.1f, 12.4f, 0f), left, 0.8f), null, close), shown,
            )
        assertEquals("FREIE!" to "carro a 12 m • 0,6 s", say(FcwLevel.CRITICAL, Kind.CAR, 0.6f))
        assertEquals("Atenção" to "moto a 12 m • 1,2 s", say(FcwLevel.ATTENTION, Kind.MOTORCYCLE, 1.2f))
        assertEquals("Pessoa à frente" to "pessoa a 12 m • 2,0 s", say(FcwLevel.INFO, Kind.PERSON, 2f))
        assertEquals("Muito perto" to "caminhão a 11 m • 0,8 s", say(FcwLevel.INFO, Kind.TRUCK, null, close = true, shown = 11.2f))
    }
}
