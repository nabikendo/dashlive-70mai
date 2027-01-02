package com.dashlive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToneGenerator
import java.io.File
import java.util.Locale

/** A Estrada na tela de verdade: a rua do mapa, o limite e os bipes, com um GPS de mentira andando. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TABLET)
class MainScreenRoadTest {
    private fun lat(y: Double) = LAT0 + y / OsmMap.M_PER_DEG_LAT

    /** Guarda no aparelho o mapa de uma avenida para o norte: 40 km/h até y = 200, depois 80 km/h. */
    private fun saveMap() {
        fun way(id: Int, n0: Int, y0: Double, y1: Double, limit: Int) =
            """{"type":"way","id":$id,"nodes":[$n0,${n0 + 1}],"geometry":[{"lat":${lat(y0)},"lon":$LON0},{"lat":${lat(y1)},"lon":$LON0}],""" +
                """"tags":{"highway":"primary","name":"Avenida A","lanes":"4","maxspeed":"$limit"}}"""
        val json = """{"elements":[${way(1, 1, -400.0, 200.0, 40)},${way(2, 2, 200.0, 2000.0, 80)}]}"""
        val dir = File(RuntimeEnvironment.getApplication().cacheDir, "osm").apply { mkdirs() }
        File(dir, "%.5f_%.5f.json".format(Locale.US, LAT0, LON0)).writeText(json)
    }

    /** Anda [seconds] s para o norte a [kmh], com uma posição do GPS por segundo. */
    private fun MainScreen.drive(fromY: Double, seconds: Int, kmh: Float): Double {
        var y = fromY
        repeat(seconds) {
            y += kmh / 3.6
            gps(lat(y), LON0, kmh, 0f)
            advance(950)
        }
        return y
    }

    /** Bipes tocados desde a última chamada (o som toca numa thread própria: espera ela terminar). */
    private fun beeps(): Int {
        Thread.sleep(150)
        return ShadowToneGenerator.getPlayedTones().size.also { ShadowToneGenerator.reset() }
    }

    /** Sem os sons da rua, o aviso na tela continua. */
    @Test fun somDoLimiteDesligadoContinuaAvisandoNaTela() {
        saveMap()
        val s = MainScreen(prefs = mapOf("alert_speed_radar" to false))
        s.gps(lat(0.0), LON0, 60f, 0f)
        s.until { s.road.street.orEmpty().contains("Avenida A") }
        beeps()
        s.drive(0.0, 4, 60f)
        assertEquals("Acima do limite", s.notice?.title)
        assertEquals(0, beeps())
        s.close()
    }

    private fun limitFollowsTheRoad(style: String) {
        saveMap()
        val s = MainScreen(prefs = mapOf("roadStyle" to style))
        s.gps(lat(0.0), LON0, 60f, 0f)
        assertTrue("o mapa guardado não carregou", s.until { s.road.street.orEmpty().contains("Avenida A") })
        var y = s.drive(0.0, 3, 60f)
        assertEquals("Máximo 40 km/h", s.notice?.detail)
        y = s.drive(y, 3, 60f)
        assertEquals(40, s.road.limitKmh)
        assertTrue(s.road.overLimit)
        assertTrue("devia ter apitado", beeps() > 0)
        y = s.drive(y, 8, 60f) // passa de y = 200: agora o limite é 80
        assertEquals(80, s.road.limitKmh)
        assertFalse(s.road.overLimit)
        assertNull(s.notice)
        beeps() // os de antes da placa de 80
        s.drive(y, 10, 60f)
        assertEquals("apitou por um limite antigo", 0, beeps())
        s.close()
    }

    @Test fun limiteAcompanhaARuaNaCena() = limitFollowsTheRoad("scene")

    /** Era o defeito: com o 3D parado, o limite ficava no último valor e o app seguia apitando. */
    @Test fun limiteAcompanhaARuaSobreOVideo() = limitFollowsTheRoad("video")

    @Test fun semGpsNaoApitaPorLimiteAntigo() {
        saveMap()
        val s = MainScreen(prefs = mapOf("roadStyle" to "video"))
        s.gps(lat(0.0), LON0, 60f, 0f)
        s.until { s.road.street.orEmpty().contains("Avenida A") }
        s.drive(0.0, 3, 60f)
        s.advance(4_500) // a última velocidade ainda vale por 4 s
        beeps()
        s.advance(60_000) // túnel, garagem: nenhuma posição nova
        assertEquals(0, beeps())
        assertNull(s.road.speedKmh)
        s.close()
    }

    /** Na volta ao app, a rua e o limite só valem com uma posição nova (o carro pode estar em outro lugar). */
    @Test fun naVoltaEsperaUmaPosicaoNova() {
        saveMap()
        val s = MainScreen(prefs = mapOf("roadStyle" to "video"))
        s.gps(lat(0.0), LON0, 36f, 0f)
        s.until { s.road.street.orEmpty().contains("Avenida A") }
        s.leave(); s.advance(5000); s.comeBack(); s.advance(1000)
        assertFalse("'${s.road.street}'", s.road.street.orEmpty().contains("Avenida A"))
        s.gps(lat(30.0), LON0, 36f, 0f); s.advance(500)
        assertTrue("'${s.road.street}'", s.road.street!!.contains("Avenida A"))
        s.close()
    }

    private companion object {
        // no meio do nada (oceano): nenhuma posição de verdade nos testes
        const val LAT0 = -30.0
        const val LON0 = -20.0
    }
}
