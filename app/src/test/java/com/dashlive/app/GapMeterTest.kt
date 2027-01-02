package com.dashlive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GapMeterTest {
    @Test fun segundosSaoMetrosDivididosPelaVelocidade() {
        val g = GapMeter().update(0L, 30f, 72f)!! // 72 km/h = 20 m/s
        assertEquals(30, g.meters)
        assertEquals(1.5f, g.seconds!!, 0.01f)
    }

    @Test fun devagarOuSemVelocidadeSoMetros() {
        assertNull(GapMeter().update(0L, 8f, 12f)!!.seconds)
        assertNull(GapMeter().update(0L, 8f, null)!!.seconds)
        assertNull("mais de 10 s não interessa", GapMeter().update(0L, 70f, 21f)!!.seconds)
    }

    @Test fun oNumeroNaoFicaTremendo() {
        val m = GapMeter()
        val shown = HashSet<Int>()
        for (i in 0 until 60) shown += m.update(i * 16L, 30f + i, 72f)!!.meters // 1 s a 60 quadros por segundo
        assertEquals("no máximo três números por segundo", 3, shown.size)
    }

    @Test fun somePorUmInstanteEFica() {
        val m = GapMeter()
        m.update(0L, 30f, 72f)
        assertNotNull(m.update(500L, null, 72f))
        assertNull(m.update(800L, null, 72f))
        assertEquals("voltou: número novo na hora", 12, m.update(820L, 12f, 72f)!!.meters)
    }
}
