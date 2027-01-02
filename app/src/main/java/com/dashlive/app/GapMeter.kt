package com.dashlive.app

import kotlin.math.roundToInt

/**
 * Distância até o carro da frente, em metros e em segundos (metros ÷ sua velocidade): a mesma distância que
 * sobra em 30 km/h é pouca em 100. O número muda no máximo a cada [REFRESH_MS], senão não dá para ler, e fica
 * [HOLD_MS] na tela se o carro some por um instante. Puro, testado em `GapMeterTest`.
 */
class GapMeter {
    /** [seconds] = null devagar ou com a velocidade desconhecida; aí só os metros dizem algo. */
    class Gap(val meters: Int, val seconds: Float?)

    private var gap: Gap? = null
    private var at = 0L
    private var seenAt = 0L

    fun update(nowMs: Long, leadM: Float?, speedKmh: Float?): Gap? {
        if (leadM == null) {
            if (nowMs - seenAt > HOLD_MS) gap = null
            return gap
        }
        seenAt = nowMs
        if (gap == null || nowMs - at >= REFRESH_MS) {
            at = nowMs
            val s = speedKmh?.takeIf { it >= MIN_KMH }?.let { leadM / (it / 3.6f) }
            gap = Gap(leadM.roundToInt(), s?.takeIf { it < 9.95f })
        }
        return gap
    }

    companion object {
        /** Abaixo de 2 s é perto; abaixo de 1 s, muito perto. */
        const val CLOSE_S = 2f
        const val TOO_CLOSE_S = 1f
        private const val MIN_KMH = 20f
        private const val REFRESH_MS = 350L
        private const val HOLD_MS = 700L
    }
}
