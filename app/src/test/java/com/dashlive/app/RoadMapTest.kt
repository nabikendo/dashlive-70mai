package com.dashlive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.IOException

class RoadMapTest {
    private fun lat(y: Double) = y / OsmMap.M_PER_DEG_LAT
    private val asked = ArrayList<Double>()
    private var answer: (Double, Double) -> Pair<OsmMap, Boolean> = { la, lo -> OsmMap(la, lo, emptyList(), emptyList()) to true }

    /** Sem threads: o pedido é respondido na hora. */
    private fun roadMap() = RoadMap(load = { la, lo -> asked += la; answer(la, lo) }, post = { it() }, nanos = { now }, background = { it() })
    private var now = 1_000_000_000L

    @Test fun pedeUmaVezEsperaSairDaArea() {
        val r = roadMap()
        r.onLocation(0.0, 0.0, null)
        assertEquals("mapa ok", r.status)
        r.onLocation(lat(100.0), 0.0, null)
        r.onLocation(lat(240.0), 0.0, null)
        assertEquals(1, asked.size)
    }

    /** O mapa guardado pode ter o centro longe daqui: vale o centro do mapa, não o do pedido. */
    @Test fun aAreaEContadaDoCentroDoMapa() {
        answer = { _, _ -> OsmMap(lat(-200.0), 0.0, emptyList(), emptyList()) to false }
        val r = roadMap()
        r.onLocation(0.0, 0.0, null)
        assertEquals("mapa guardado", r.status)
        r.reload(); answer = { la, lo -> OsmMap(la, lo, emptyList(), emptyList()) to false }
        r.onLocation(lat(60.0), 0.0, null) // 260 m do centro daquele mapa
        assertEquals(2, asked.size)
    }

    @Test fun falhaContaOMotivoEGuardaOMapaAntigo() {
        val r = roadMap()
        r.onLocation(0.0, 0.0, null)
        val old = r.route.map
        answer = { _, _ -> throw IOException("sem internet e sem mapa guardado aqui") }
        r.reload()
        r.onLocation(lat(10.0), 0.0, null)
        assertEquals("mapa: sem internet e sem mapa guardado aqui", r.status)
        assertSame(old, r.route.map)
    }

    @Test fun naoPedeDeNovoLogoDepoisDeFalhar() {
        answer = { _, _ -> throw IOException("fora do ar") }
        val r = roadMap()
        r.onLocation(0.0, 0.0, null)
        now += 14_000_000_000L
        r.onLocation(0.0, 0.0, null)
        assertEquals(1, asked.size)
        assertNull(r.route.map)
        now += 2_000_000_000L // 16 s depois
        r.onLocation(0.0, 0.0, null)
        assertEquals(2, asked.size)
    }
}
