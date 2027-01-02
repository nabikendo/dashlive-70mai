package com.dashlive.app

/**
 * Velocidade do seu carro nos últimos segundos. A imagem chega atrasada, então o aviso precisa da
 * velocidade de quando ela foi feita e da de agora. Kotlin puro (testado em EgoSpeedTest).
 */
class EgoSpeed {
    private class Sample(val t: Long, val kmh: Float?)
    private val q = ArrayDeque<Sample>()

    /** [kmh] = o que o OBD ou o GPS diz agora; null = não se sabe. */
    fun add(nowMs: Long, kmh: Float?) {
        if (q.isNotEmpty() && nowMs <= q.last().t) return
        q.addLast(Sample(nowMs, kmh))
        while (q.size > 2 && nowMs - q.first().t > KEEP_MS) q.removeFirst()
    }

    fun reset() = q.clear()

    /** Velocidade (km/h) no instante [tMs]; antes do começo vale a mais antiga. */
    fun at(tMs: Long): Float? = (q.lastOrNull { it.t <= tMs } ?: q.firstOrNull())?.kmh

    /** Já está freando (ou tirou o pé): perdeu velocidade nos últimos ~2 s. */
    fun slowing(nowMs: Long): Boolean {
        val now = mean(nowMs - 400, nowMs) ?: return false
        val old = mean(nowMs - 2200, nowMs - 1600) ?: return false
        return (old - now) / 3.6f / 1.7f >= SLOWING_MS2
    }

    private fun mean(from: Long, to: Long): Float? {
        val v = q.filter { it.t in from..to }.mapNotNull { it.kmh }
        return if (v.isEmpty()) null else v.average().toFloat()
    }

    companion object {
        private const val KEEP_MS = 4000L
        /** Freada leve (m/s²). */
        const val SLOWING_MS2 = 0.8f
    }
}
