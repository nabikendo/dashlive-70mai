package com.dashlive.app

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * Curva da faixa azul na próxima manobra da navegação: um arco e depois reto pela rua nova.
 * Coordenadas da cena 3D (x = direita, z = para trás). Kotlin puro, testado em TurnPathTest.
 */
object TurnPath {
    /** Raio da curva (m), o de uma esquina comum. */
    const val RADIUS = 7f

    /** Quantos metros antes da esquina a curva começa, para terminar alinhada com a rua nova. */
    fun lead(angle: Float): Float = RADIUS * min(tan(min(abs(angle), 2.8f) / 2f), 1.5f)

    /** Comprimento do arco (m). */
    fun arc(angle: Float): Float = RADIUS * abs(angle)

    /**
     * Ponto a [u] m do começo da curva, que está em ([x], [z]) com a frente para ([dx], [dz]).
     * [angle] em radianos, direita +. Saída: x, z e a nova direção (dx, dz).
     */
    fun follow(x: Float, z: Float, dx: Float, dz: Float, angle: Float, u: Float, out: FloatArray) {
        val side = if (angle < 0f) -1f else 1f
        val phi = min(u.coerceAtLeast(0f) / RADIUS, abs(angle))
        val rest = u - RADIUS * phi // reto: antes do arco (u < 0) ou depois dele
        val fwd = RADIUS * sin(phi) + rest * cos(phi)
        val lat = side * (RADIUS * (1f - cos(phi)) + rest * sin(phi))
        // direita da direção (dx, dz) = (-dz, dx)
        out[0] = x + dx * fwd - dz * lat
        out[1] = z + dz * fwd + dx * lat
        out[2] = dx * cos(phi) - dz * side * sin(phi)
        out[3] = dz * cos(phi) + dx * side * sin(phi)
    }
}
