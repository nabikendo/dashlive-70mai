package com.dashlive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** Viagens na tela de verdade: gravar, reproduzir, sair do app no meio e voltar. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TABLET)
class MainScreenTripTest {
    private val dir get() = File(RuntimeEnvironment.getApplication().getExternalFilesDir(null), "viagens").apply { mkdirs() }
    private fun trips() = TripLog.list(dir)

    /** Viagem gravada de 2 min, a 36 km/h. */
    private fun savedTrip() = File(dir, "viagem_20261201_080000.csv").apply {
        writeText(TripLog.HEADER + "\n" + (0..120).joinToString("\n") {
            TripLog.line(TripPoint(it * 1000L, -30.0 + it * 10 / OsmMap.M_PER_DEG_LAT, -20.0, 36f, 0f))
        })
    }

    @Test fun aReproducaoContinuaDepoisDeSairEVoltar() {
        val f = savedTrip()
        val s = MainScreen()
        s.activity.road.trips.start(f)
        s.advance(20_000)
        assertEquals(36f, s.road.speedKmh!!, 0.1f)
        assertFalse("o GPS não entra na reprodução", s.gpsRequested)
        s.leave(); s.advance(600_000); s.comeBack() // 10 min em outro app
        s.advance(5_000)
        assertTrue("a reprodução parou", s.activity.road.trips.replaying)
        assertEquals("a velocidade não anda", 36f, s.road.speedKmh!!, 0.1f)
        assertFalse("o GPS voltou no meio da reprodução", s.gpsRequested)
        s.advance(90_000) // 115 s de 120
        assertTrue("o tempo fora do app contou", s.activity.road.trips.replaying)
        s.advance(6_000)
        assertFalse("não acabou", s.activity.road.trips.replaying)
        s.close()
    }

    @Test fun oGpsVoltaQuandoAReproducaoPara() {
        val f = savedTrip()
        val s = MainScreen()
        assertTrue(s.gpsRequested)
        s.activity.road.trips.start(f)
        s.advance(5_000)
        s.activity.road.trips.stop()
        assertTrue("a Estrada ficou sem GPS", s.gpsRequested)
        assertNull("velocidade da viagem na tela", s.road.speedKmh)
        s.gps(-30.0, -20.0, 54f, 90f)
        assertEquals(54f, s.road.speedKmh!!, 0.1f)
        assertEquals("a viagem de verdade não foi gravada", 2, trips().size)
        s.close()
    }

    @Test fun naReproducaoOAvisoDeColisaoNaoUsaAVelocidadeDaViagem() {
        val f = savedTrip()
        val s = MainScreen()
        s.activity.road.trips.start(f)
        s.advance(5_000)
        assertNull(s.activity.road.speed())
        s.close()
    }

    @Test fun gravaUmPontoPorSegundoComAEstradaAberta() {
        val s = MainScreen()
        for (i in 0 until 10) { s.gps(-30.0 + i * 10 / OsmMap.M_PER_DEG_LAT, -20.0, 36f, 0f); s.advance(950) }
        s.close()
        assertEquals(10, TripLog.parse(trips().single().readText()).size)
    }

    @Test fun semPosicaoNaoDeixaViagemVazia() {
        val s = MainScreen()
        s.advance(5_000)
        s.close()
        assertEquals(0, dir.list()!!.size)
    }

    /** Fechar a Estrada no meio da reprodução também encerra a reprodução. */
    @Test fun fecharAEstradaParaAReproducao() {
        val f = savedTrip()
        val s = MainScreen()
        s.activity.road.trips.start(f)
        s.advance(2_000)
        s.activity.findViewById<android.view.View>(R.id.btnRoad).performClick()
        s.advance(500)
        assertFalse(s.activity.road.trips.replaying)
        assertFalse("sem Estrada e sem ADAS o GPS fica desligado", s.gpsRequested)
        s.close()
    }

    @Test fun aListaMostraAViagem() {
        savedTrip()
        val s = MainScreen()
        s.activity.findViewById<android.view.View>(R.id.btnRoad).performLongClick()
        s.advance(300)
        assertNotNull(s.dialog)
        s.close()
    }
}
