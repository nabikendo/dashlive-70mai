package com.dashlive.app

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.hypot

class TurnPathTest {
    private val right = (PI / 2).toFloat()
    private val out = FloatArray(4)

    @Test fun rightTurnEndsOnTheNewStreet() {
        // carro andando para a frente (-z); a esquina está a lead() m do começo da curva
        val corner = -TurnPath.lead(right)
        TurnPath.follow(0f, 0f, 0f, -1f, right, TurnPath.arc(right) + 20f, out)
        assertEquals("alinhado com a rua nova", corner, out[1], 0.01f)
        assertEquals("20 m depois da curva, para a direita", TurnPath.RADIUS + 20f, out[0], 0.01f)
        assertEquals(1f, out[2], 0.001f)
        assertEquals(0f, out[3], 0.001f)
    }

    @Test fun leftIsMirrored() {
        val r = FloatArray(4)
        for (u in listOf(0f, 3f, 8f, 15f, 30f)) {
            TurnPath.follow(0f, 0f, 0f, -1f, right, u, r)
            TurnPath.follow(0f, 0f, 0f, -1f, -right, u, out)
            assertEquals(-r[0], out[0], 0.001f); assertEquals(r[1], out[1], 0.001f)
            assertEquals(-r[2], out[2], 0.001f); assertEquals(r[3], out[3], 0.001f)
        }
    }

    @Test fun continuousAndUnitSpeed() {
        // sem saltos: cada passo de 0,1 m anda 0,1 m, também saindo de uma direção inclinada
        for (deg in listOf(-180f, -130f, -40f, 20f, 90f, 180f)) {
            val a = Math.toRadians(deg.toDouble()).toFloat()
            var px = 0f; var pz = 0f; var first = true
            var u = -3f
            while (u < 50f) {
                TurnPath.follow(5f, -10f, 0.6f, -0.8f, a, u, out)
                if (!first) assertEquals("grau $deg em $u m", 0.1f, hypot(out[0] - px, out[1] - pz), 0.002f)
                assertEquals(1f, hypot(out[2], out[3]), 0.001f)
                px = out[0]; pz = out[1]; first = false
                u += 0.1f
            }
        }
    }

    @Test fun uTurnComesBack() {
        val a = -PI.toFloat()
        TurnPath.follow(0f, 0f, 0f, -1f, a, TurnPath.arc(a), out)
        assertEquals(-2 * TurnPath.RADIUS, out[0], 0.01f)
        assertEquals(1f, out[3], 0.001f) // de frente para trás
    }
}
