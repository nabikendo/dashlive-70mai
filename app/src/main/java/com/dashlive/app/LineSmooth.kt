package com.dashlive.app

import kotlin.math.hypot

/** Quanto (m) um ponto da rua pode sair do lugar ao suavizar. */
private const val MAX_MOVE_M = 1.5f

/**
 * Tira o zigue-zague de uma linha (xy intercalado): cada ponto interno vai um pouco na direção dos dois vizinhos,
 * o mesmo tanto para cada lado, e nunca mais de [MAX_MOVE_M] do lugar original. Sem esses dois cuidados, uma reta
 * comprida seguida de curva puxava o começo da curva dezenas de metros para trás, e a rua saía de debaixo do
 * carro. As pontas ficam fixas e o número de pontos não muda: o mapa casa os trechos pelo índice dos nós.
 */
internal fun smoothLine(xy: FloatArray, passes: Int = 2) {
    val n = xy.size / 2
    if (n < 3) return
    val original = xy.copyOf()
    val next = xy.copyOf()
    repeat(passes) {
        for (i in 2 until (n - 1) * 2 step 2) {
            val x = xy[i]; val y = xy[i + 1]
            val ax = xy[i - 2] - x; val ay = xy[i - 1] - y
            val bx = xy[i + 2] - x; val by = xy[i + 3] - y
            val la = hypot(ax, ay); val lb = hypot(bx, by)
            val k = 0.25f * minOf(la, lb)
            if (k < 1e-3f) continue // pontos repetidos
            val dx = x + k * (ax / la + bx / lb) - original[i]
            val dy = y + k * (ay / la + by / lb) - original[i + 1]
            val cut = minOf(1f, MAX_MOVE_M / hypot(dx, dy).coerceAtLeast(1e-6f))
            next[i] = original[i] + dx * cut
            next[i + 1] = original[i + 1] + dy * cut
        }
        next.copyInto(xy)
    }
}
