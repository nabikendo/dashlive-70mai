package com.dashlive.app

import kotlin.math.abs

/**
 * Passou do limite de velocidade: dispara ao passar dele (com [marginKmh] de folga) e de novo a cada [repeatMs]
 * enquanto continuar acima. Só rearma dentro do limite: andando em volta da folga não fica apitando. Puro,
 * testado em RoadAlertsTest.
 */
class SpeedAlarm(private val repeatMs: Long = 5_000L, private val marginKmh: Float = 3f) {
    private var limit: Int? = null
    private var lastAt: Long? = null

    /** Quantas vezes já disparou desde que passou deste limite; 0 = ainda não passou. */
    var count = 0
        private set

    fun update(nowMs: Long, speedKmh: Float?, limitKmh: Int?): Boolean {
        if (limitKmh != limit) { limit = limitKmh; count = 0 } // outra rua, outro limite: conta como nova passagem
        if (limitKmh == null || (speedKmh != null && speedKmh <= limitKmh)) { count = 0; lastAt = null; return false }
        if (speedKmh == null || speedKmh <= limitKmh + marginKmh) return false
        if (lastAt?.let { nowMs - it < repeatMs } == true) return false
        lastAt = nowMs
        count++
        return true
    }
}

/**
 * Radar à frente: dispara uma vez quando a distância cai para dentro de [warnM] metros, e uma vez para cada
 * radar quando há um depois do outro. Rearma quando o carro se afasta ([clearM], com folga).
 */
class RadarAlarm(private val warnM: Float = 300f, private val clearM: Float = 350f) {
    private var inside = false
    private var last: Float? = null

    fun update(distanceM: Float?): Boolean {
        // passou por um radar e a distância pulou para mais longe: agora é o próximo
        val next = last?.let { distanceM != null && it <= PASSED_M && distanceM > it + PASSED_M } == true
        last = distanceM
        if (distanceM == null || distanceM > clearM || next) inside = false
        if (distanceM == null || distanceM > warnM || inside) return false
        inside = true
        return true
    }

    private companion object { const val PASSED_M = 40f }
}

/**
 * O carro da frente andou e você continua parado (semáforo, fila). Precisa ter visto os dois parados por
 * [STILL_MS]; dispara uma vez por parada. O carro da frente sumir da imagem não conta: pode ser só o detector.
 */
class LeadMoved {
    /** Distância até o carro da frente com os dois parados. */
    private var still: Float? = null
    private var near = 0f
    private var nearSince = 0L
    private var awaySince: Long? = null
    private var done = false

    fun update(nowMs: Long, speedKmh: Float?, leadM: Float?): Boolean {
        if (speedKmh == null || speedKmh > STOPPED_KMH) { still = null; near = 0f; awaySince = null; done = false; return false }
        if (leadM == null) { awaySince = null; return false }
        val s = still
        if (!done && s != null && leadM >= s + MOVED_M) {
            val since = awaySince ?: nowMs.also { awaySince = it }
            if (nowMs - since >= MOVED_MS) { done = true; return true }
            return false
        }
        awaySince = null
        if (abs(leadM - near) > STILL_M) { near = leadM; nearSince = nowMs }
        else if (nowMs - nearSince >= STILL_MS) still = near.takeIf { it <= FAR_M }
        return false
    }

    companion object {
        /** Até aqui (km/h) conta como parado: o GPS não fica cravado no zero. */
        const val STOPPED_KMH = 3f
        private const val STILL_MS = 2000L
        private const val STILL_M = 1f
        private const val MOVED_M = 4f
        private const val MOVED_MS = 600L
        /** Mais longe que isto não é fila: você parou por outro motivo. */
        private const val FAR_M = 12f
    }
}

/** Placa de PARE: só vale depois de vista duas vezes em pouco tempo; uma vez só pode ser engano do detector. */
class StopSign {
    private var seenAt = 0L
    @Volatile private var sureAt = 0L

    fun seen(nowMs: Long) {
        if (seenAt != 0L && nowMs - seenAt <= 1500) sureAt = nowMs
        seenAt = nowMs
    }

    fun ahead(nowMs: Long) = sureAt != 0L && nowMs - sureAt < 2000
}

/**
 * Velocidade do GPS sem o ruído de quando o carro está parado: dentro de casa o S24 FE marcou
 * 9 km/h parado (26/11/2026). Parado ou com erro maior que o valor = 0 km/h.
 */
object GpsSpeed {
    /** Abaixo disso (m/s) conta como parado: 1,4 m/s ≈ 5 km/h. */
    const val STILL_MPS = 1.4f

    /** [speedAccMps] e [horizAccM] são a precisão informada pelo GPS (null = não informada). */
    fun kmh(speedMps: Float, speedAccMps: Float?, horizAccM: Float?): Float {
        if (speedMps < STILL_MPS) return 0f
        if (speedAccMps != null && speedAccMps >= speedMps) return 0f // erro maior que a própria velocidade
        if (horizAccM != null && horizAccM > 25f && speedMps < 4f) return 0f // posição ruim e devagar: ruído
        return speedMps * 3.6f
    }
}
