package com.dashlive.app.headunit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavStepTest {

    private fun step(
        type: Int = 4, side: Int = 2, dist: Int = 200, road: String? = "Av. Brasil", current: String? = "Rua A",
        text: String? = "Virar", exit: Int = 0, total: Int = -1, eta: String? = "", at: Long = 1000L,
    ) = NavStep.of(type, side, dist, road, current, text, exit, total, eta, at)

    @Test fun rightTurn() {
        val s = step()!!
        assertEquals("Vire à direita", s.instruction)
        assertEquals("200 m", s.distanceText)
        assertEquals("Av. Brasil", s.road)
        assertEquals(90f, s.bendDeg, 0f)
        assertEquals("", s.arrivalText)
    }

    @Test fun sidesAndKinds() {
        assertEquals("Vire à esquerda", step(side = 1)!!.instruction)
        assertEquals(-90f, step(side = 1)!!.bendDeg, 0f)
        assertEquals("Pegue a saída à direita", step(type = 8)!!.instruction)
        // "mantenha-se" chega como STRAIGHT com lado; sem lado é em frente e não curva
        assertEquals("Mantenha-se à esquerda", step(type = 14, side = 1)!!.instruction)
        assertEquals("Siga em frente", step(type = 14, side = 3)!!.instruction)
        assertEquals(0f, step(type = 14, side = 3)!!.bendDeg, 0f)
        assertEquals("Destino à direita", step(type = 19)!!.instruction)
        assertEquals(0f, step(type = 19)!!.bendDeg, 0f)
    }

    @Test fun roundaboutExit() {
        assertEquals("Na rotatória, 2ª saída", step(type = 13, side = 3, exit = 2)!!.instruction)
        assertEquals("Entre na rotatória", step(type = 13, side = 3, exit = 0)!!.instruction)
        assertEquals("Entre na rotatória", step(type = 11, side = 3, exit = -1)!!.instruction)
        assertEquals(0f, step(type = 13, exit = 2)!!.bendDeg, 0f)
    }

    @Test fun unknownTypeUsesTheirText() {
        assertEquals("Pegar o túnel", step(type = 15, text = " Pegar o\ntúnel ")!!.instruction)
        assertEquals("Siga a rota", step(type = 0, text = null)!!.instruction)
    }

    @Test fun emptyMessageMeansNavigationEnded() {
        // o que o Open Headunit manda no fim: tipo 0, sem ruas, distâncias -1, texto "Ação"
        assertNull(step(type = 0, side = 3, dist = -1, road = "", current = "", text = "Ação"))
        assertNull(step(type = 0, side = 3, dist = -1, road = null, current = null, text = null, eta = null))
        // só a rua atual ainda é navegação
        assertEquals("", step(type = 0, side = 3, dist = -1, road = "", current = "Rua A")!!.distanceText)
    }

    @Test fun distances() {
        assertEquals("agora", step(dist = 10)!!.distanceText)
        assertEquals("agora", step(dist = 0)!!.distanceText)
        assertEquals("20 m", step(dist = 18)!!.distanceText)
        assertEquals("990 m", NavStep.distance(994))
        assertEquals("1,0 km", NavStep.distance(996))
        assertEquals("1,3 km", NavStep.distance(1250))
        assertEquals("9,9 km", NavStep.distance(9949))
        assertEquals("10 km", NavStep.distance(9950))
        assertEquals("12 km", NavStep.distance(12_300))
    }

    @Test fun arrival() {
        assertEquals("Chegada 18:42 • 12 km", step(eta = "18:42", total = 12_300)!!.arrivalText)
        assertEquals("Chegada 18:42", step(eta = "18:42")!!.arrivalText)
        assertEquals("3,4 km", step(total = 3400)!!.arrivalText)
    }

    @Test fun textFromOtherAppIsBounded() {
        val s = step(road = "x".repeat(5000), eta = "y".repeat(5000))!!
        assertEquals(80, s.road.length)
        assertEquals(16, s.eta.length)
    }

    @Test fun expires() {
        val s = step(at = 0L)!!
        assertFalse(s.expired(20_000, 60f))
        assertTrue("andando há 31 s sem notícia", s.expired(31_000, 60f))
        assertFalse("parado no semáforo a manobra vale", s.expired(120_000, 0f))
        assertFalse(s.expired(120_000, null))
        assertTrue(s.expired(301_000, 0f))
    }
}
