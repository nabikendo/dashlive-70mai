package com.dashlive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteTrackerTest {
    // mapa de mentira em volta de (0, 0), em metros (x = leste, y = norte), como no OsmMapTest
    private fun lat(y: Double) = y / OsmMap.M_PER_DEG_LAT
    private fun lon(x: Double) = x / OsmMap.M_PER_DEG_LON

    private fun way(id: Long, tags: String, vararg pts: Triple<Long, Double, Double>): String {
        val nodes = pts.joinToString(",") { it.first.toString() }
        val geom = pts.joinToString(",") { """{"lat":${lat(it.third)},"lon":${lon(it.second)}}""" }
        return """{"type":"way","id":$id,"nodes":[$nodes],"geometry":[$geom],"tags":{$tags}}"""
    }

    private fun radar(id: Long, y: Double) =
        """{"type":"node","id":$id,"lat":${lat(y)},"lon":${lon(0.0)},"tags":{"highway":"speed_camera"}}"""

    /** Avenida reta para o norte: 40 km/h até y = 400, depois 80 km/h; radar em y = 350. */
    private val avenue = OsmMap.parse("""{"elements":[
        ${way(1, "\"highway\":\"primary\",\"name\":\"Avenida A\",\"lanes\":\"4\",\"maxspeed\":\"40\"", Triple(1, 0.0, -200.0), Triple(2, 0.0, 0.0), Triple(3, 0.0, 400.0))},
        ${way(2, "\"highway\":\"primary\",\"name\":\"Avenida A\",\"lanes\":\"4\",\"maxspeed\":\"80\"", Triple(3, 0.0, 400.0), Triple(4, 0.0, 2000.0))},
        ${radar(10, 350.0)}
    ]}""", 0.0, 0.0)

    /** Anda no mapa com um GPS de 1 posição por segundo; [each] é chamado a cada passo de 80 ms. */
    private class Drive(val r: RouteTracker) {
        var now = 1_000_000_000L
        var y = 0.0
        private var lastFix = -1L
        fun go(seconds: Double, kmh: Float, gps: Boolean = true, each: (Double) -> Unit = {}) {
            val end = now + (seconds * 1e9).toLong()
            while (now < end) {
                now += 80_000_000L
                y += kmh / 3.6 * 0.08
                if (gps && now - lastFix >= 1_000_000_000L) {
                    lastFix = now
                    r.onLocation(y / OsmMap.M_PER_DEG_LAT, 0.0, 0f, now)
                }
                r.advance(now, kmh / 3.6f)
                each(y)
            }
        }
    }

    private fun tracker(map: OsmMap = avenue) = RouteTracker().apply { setMap(map) }

    @Test fun sabeARuaEOLimite() {
        val d = Drive(tracker())
        d.go(2.0, 36f)
        assertEquals("Avenida A • 2 faixas", d.r.info!!.streetText)
        assertEquals(40, d.r.info!!.limitKmh)
    }

    @Test fun oLimiteMudaComARua() {
        val d = Drive(tracker())
        d.go(38.0, 36f) // 380 m: ainda nos 40 km/h
        assertEquals(40, d.r.info!!.limitKmh)
        d.go(4.0, 36f) // passou de 400 m
        assertEquals(80, d.r.info!!.limitKmh)
    }

    /** A distância é do carro até o radar, não do ponto onde o trecho foi montado (até 90 m atrás). */
    @Test fun aDistanciaDoRadarEADoCarro() {
        val d = Drive(tracker())
        var checked = 0
        d.go(34.0, 36f) { y ->
            val m = d.r.info?.radarM
            if (y > 55.0 && y < 340.0) {
                assertNotNull("sem radar a ${350 - y} m", m)
                assertEquals(350.0 - y, m!!.toDouble(), 6.0)
                checked++
            }
        }
        assertTrue(checked > 300)
    }

    @Test fun radarQueFicouParaTrasSome() {
        val d = Drive(tracker())
        d.go(36.5, 36f) // 365 m: 15 m depois do radar
        assertNull(d.r.info!!.radarM)
    }

    @Test fun avisaDoRadarAos300Metros() {
        val d = Drive(tracker())
        val alarm = RadarAlarm()
        var firedAt = -1.0
        d.go(34.0, 36f) { y -> if (alarm.update(d.r.info?.radarM)) { assertEquals("avisou duas vezes", -1.0, firedAt, 0.0); firedAt = 350 - y } }
        assertEquals(300.0, firedAt, 8.0)
    }

    /** Duas telas chamando ao mesmo tempo (cena 3D e laço de detecção) não fazem o carro andar em dobro. */
    @Test fun duasChamadasNaoDobramAVelocidade() {
        val r = tracker()
        r.onLocation(0.0, 0.0, 0f, 1_000_000_000L)
        r.advance(1_000_000_000L, 10f)
        for (i in 1..50) {
            val t = 1_000_000_000L + i * 100_000_000L
            r.advance(t, 10f)
            r.advance(t - 5_000_000L, 10f) // quadro um pouco mais velho
            r.advance(t, 10f)
        }
        val (la, _) = r.carLatLon()!!
        assertEquals(50.0, la * OsmMap.M_PER_DEG_LAT, 0.5) // 5 s a 10 m/s
    }

    @Test fun semPosicaoNovaNaoAvisaNadaVelho() {
        val d = Drive(tracker())
        d.go(5.0, 36f)
        d.go(20.0, 36f, gps = false) // túnel: ainda vale
        assertNotNull(d.r.info)
        d.go(15.0, 36f, gps = false) // 35 s sem GPS
        assertNull(d.r.info)
        d.go(1.5, 36f)
        assertNotNull("volta a valer com uma posição nova", d.r.info)
    }

    @Test fun esquecidoSoVoltaComPosicaoNova() {
        val d = Drive(tracker())
        d.go(5.0, 36f)
        d.r.forget()
        d.r.advance(d.now + 80_000_000L, 10f)
        assertNull(d.r.info)
        assertNull(d.r.corridor)
        d.go(1.5, 36f)
        assertEquals("Avenida A", d.r.info!!.street)
    }

    /** App em segundo plano: o desenho continua, mas os avisos só voltam com uma posição nova. */
    @Test fun pausadoGuardaODesenhoMasNaoAvisa() {
        val d = Drive(tracker())
        d.go(5.0, 36f)
        d.r.pause()
        d.r.advance(d.now + 80_000_000L, 10f)
        assertNull(d.r.info)
        assertNotNull(d.r.corridor)
        d.go(1.5, 36f)
        assertEquals(40, d.r.info!!.limitKmh)
    }

    @Test fun foraDaRuaNaoInventa() {
        val r = tracker()
        r.onLocation(lat(50.0), lon(200.0), 0f, 1_000_000_000L) // 200 m ao lado
        r.advance(1_000_000_000L, 10f)
        assertNull(r.info)
        assertNull(r.corridor)
    }

    @Test fun mapaNovoContinuaDeOndeOCarroEsta() {
        val r = tracker().apply { simulated = true }
        r.onLocation(0.0, 0.0, 0f, 1_000_000_000L)
        var t = 1_000_000_000L
        repeat(250) { t += 80_000_000L; r.advance(t, 10f) } // 20 s a 10 m/s, sem outra posição
        val before = r.carLatLon()!!.first * OsmMap.M_PER_DEG_LAT
        assertEquals(200.0, before, 2.0)
        r.setMap(avenue)
        r.advance(t, 10f)
        assertEquals("o carro voltou para trás", before, r.carLatLon()!!.first * OsmMap.M_PER_DEG_LAT, 2.0)
    }

    /** Cruzamento em T (ou rua sem saída): o trecho acaba ali, e não pode ser refeito sem parar. */
    @Test fun noCruzamentoEmTNaoRefazSemParar() {
        val t = OsmMap.parse("""{"elements":[
            ${way(1, "\"highway\":\"residential\",\"name\":\"Rua B\"", Triple(1, 0.0, -50.0), Triple(2, 0.0, 200.0))},
            ${way(2, "\"highway\":\"residential\"", Triple(3, -100.0, 200.0), Triple(2, 0.0, 200.0), Triple(4, 100.0, 200.0))}
        ]}""", 0.0, 0.0)
        val d = Drive(tracker(t))
        val built = HashSet<Any>()
        var steps = 0
        d.go(19.0, 36f) { d.r.corridor?.let { built += it }; steps++ }
        assertTrue("trecho refeito ${built.size} vezes em $steps passos", built.size <= 8)
    }
}
