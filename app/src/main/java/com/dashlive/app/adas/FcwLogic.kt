package com.dashlive.app.adas

import com.dashlive.app.EgoSpeed
import com.dashlive.app.Kind
import com.dashlive.app.RoadTracker
import com.dashlive.app.Tracked
import kotlin.math.abs

enum class FcwLevel { NONE, INFO, ATTENTION, CRITICAL }

/**
 * Multiplica o tempo medido antes de comparar com os limites: Alta (×0,7) faz o tempo parecer menor e
 * alerta mais cedo; Baixa (×1,3) alerta mais tarde.
 */
enum class Sensitivity(val factor: Float) { LOW(1.3f), MEDIUM(1.0f), HIGH(0.7f) }

/**
 * Objeto em alerta. [leftS] = segundos que faltam para bater, a partir de agora (null = não está
 * chegando perto); [gapS] = distância em segundos até ele, na sua velocidade.
 */
class FcwTarget(val obj: Tracked, val leftS: Float?, val gapS: Float)

/**
 * [sound] = nível que deve tocar agora (só ao SUBIR de nível e fora do intervalo mínimo).
 * [tooClose] = o aviso é de distância curta demais, não de batida.
 */
class FcwResult(val level: FcwLevel, val target: FcwTarget?, val sound: FcwLevel?, val tooClose: Boolean = false) {
    companion object { val NONE = FcwResult(FcwLevel.NONE, null, null) }
}

/**
 * Aviso de colisão frontal (FCW) com câmera única. Kotlin puro (testado em FcwLogicTest). A distância e a
 * aproximação vêm prontas do [com.dashlive.app.RoadTracker].
 *
 * - Zona do seu carro: até [RoadTracker.EGO_HALF_M] do centro; quem vai passar ao lado (curva, troca de faixa) e quem
 *   vem na outra mão não contam.
 * - **Tempo até bater, contado de agora.** A imagem da câmera chega com [delayS] de atraso: a conta usa
 *   a velocidade do carro na hora da imagem e a de agora. Sem isso o "FREIE!" só tocaria depois da batida.
 *   Informativo < 2,5 s; Atenção < 1,5 s; Crítico < 0,8 s. Na dúvida sobre a aproximação, vale a menor.
 * - **Perto demais** (acima de 40 km/h, atrás de um veículo): menos de 1 s por 2 s seguidos = Informativo;
 *   menos de 0,5 s por 1 s = Atenção. Metros fixos apitavam no trânsito normal e pouco diziam na rodovia.
 * - Já freando: só o Crítico vale. Abaixo de 20 km/h, ou sem velocidade, não alerta.
 * - Sobe de nível com 2 quadros seguidos, desce depois de 0,8 s sem a condição.
 */
internal class FcwLogic {
    var sensitivity = Sensitivity.MEDIUM
    /** Atraso da imagem (s): 0,8 a 1,2 s na A200. */
    var delayS = A200_DELAY_S

    private var level = FcwLevel.NONE
    private var tooClose = false
    private var upFrames = 0
    private var upLevel = FcwLevel.NONE
    private var downSince: Long? = null
    private var near1Since: Long? = null
    private var near05Since: Long? = null
    private var lastTarget: FcwTarget? = null
    private val lastSound = LongArray(FcwLevel.values().size) { Long.MIN_VALUE / 2 }
    private var lastCloseSound = Long.MIN_VALUE / 2

    fun reset() {
        level = FcwLevel.NONE
        tooClose = false
        upFrames = 0; downSince = null; near1Since = null; near05Since = null
        lastTarget = null
    }

    /** Uma passada do detector. [ego] = velocidade do seu carro; [nowMs] = relógio monotônico. */
    fun update(objs: List<Tracked>, ego: EgoSpeed, nowMs: Long): FcwResult {
        val kmh = ego.at(nowMs)
        if (kmh == null || kmh < MIN_EGO_KMH) { reset(); return FcwResult.NONE }
        val v = kmh / 3.6f
        val vImg = (ego.at(nowMs - (delayS * 1000).toLong()) ?: kmh) / 3.6f
        val slowing = ego.slowing(nowMs)

        // 1) tempo até bater
        var best: FcwTarget? = null
        var bestLevel = FcwLevel.NONE
        var lead: FcwTarget? = null
        for (o in objs) {
            if (!o.current || o.oncoming || o.kind == Kind.BICYCLE || abs(o.lateralM) >= RoadTracker.EGO_HALF_M) continue
            val t = FcwTarget(o, left(o, vImg, v), o.distanceM / vImg.coerceAtLeast(1f))
            if (o.kind != Kind.PERSON && (lead == null || o.distanceM < lead.obj.distanceM)) lead = t
            val lv = rawLevel(t.leftS, sensitivity)
            if (lv != FcwLevel.NONE && (best == null || t.leftS!! < best.leftS!!)) { best = t; bestLevel = lv }
        }

        // 2) perto demais do veículo que você segue
        val gap = lead?.takeIf { kmh >= MIN_GAP_KMH && (it.obj.closingMs ?: Float.MAX_VALUE) < v / 2f }
            ?.let { it.gapS * sensitivity.factor } ?: Float.MAX_VALUE
        near1Since = if (gap < GAP_INFO_S) near1Since ?: nowMs else null
        near05Since = if (gap < GAP_ATTENTION_S) near05Since ?: nowMs else null
        val gapLevel = when {
            near05Since?.let { nowMs - it >= 1000 } == true -> FcwLevel.ATTENTION
            near1Since?.let { nowMs - it >= 2000 } == true -> FcwLevel.INFO
            else -> FcwLevel.NONE
        }
        var byGap = false
        if (gapLevel > bestLevel) { best = lead; bestLevel = gapLevel; byGap = true }

        // 3) já está freando: os avisos mais leves só atrapalhariam
        if (slowing && bestLevel < FcwLevel.CRITICAL) bestLevel = FcwLevel.NONE

        // 4) sobe com 2 quadros seguidos, desce depois de um tempo sem a condição
        var sound: FcwLevel? = null
        when {
            bestLevel > level -> {
                downSince = null
                upLevel = if (upFrames == 0) bestLevel else minOf(upLevel, bestLevel)
                upFrames++
                if (upFrames >= UP_FRAMES) {
                    level = upLevel
                    tooClose = byGap
                    upFrames = 0
                    val quiet = nowMs - lastSound[level.ordinal] < COOLDOWN_MS || (byGap && nowMs - lastCloseSound < CLOSE_COOLDOWN_MS)
                    if (!quiet) {
                        sound = level
                        lastSound[level.ordinal] = nowMs
                        if (byGap) lastCloseSound = nowMs
                    }
                }
            }
            bestLevel < level -> {
                upFrames = 0
                val since = downSince ?: nowMs.also { downSince = it }
                if (nowMs - since >= DOWN_MS) { level = bestLevel; tooClose = byGap; downSince = null }
            }
            else -> { upFrames = 0; downSince = null; tooClose = byGap }
        }
        if (best != null && bestLevel >= level) lastTarget = best
        if (level == FcwLevel.NONE) lastTarget = null
        return FcwResult(level, lastTarget, sound, tooClose && level != FcwLevel.NONE)
    }

    /** Segundos que faltam para bater, a partir de agora; null = não está chegando perto ou vai passar ao lado. */
    private fun left(o: Tracked, vImg: Float, vNow: Float): Float? {
        // o que está parado chega na sua velocidade, e o que anda no seu sentido, mais devagar: bem mais depressa
        // que isso só quem vem na outra mão ou uma medida errada (curva fechada, um carro encobrindo outro)
        if (o.closingMs != null && o.closingMs - o.closingErrMs > vImg * 1.2f + 3f) return null
        // uma pessoa ainda sem medida conta como parada na rua
        val c = o.closingMs?.let { (it - o.closingErrMs / 2f).coerceAtMost(vImg + 1f) }
            ?: if (o.kind == Kind.PERSON && o.confirmed) vImg else return null
        if (o.passesAtM != null && abs(o.passesAtM) > PASS_M) return null
        val cNow = c + vNow - vImg // desde a imagem, o seu carro acelerou ou freou
        if (cNow < MIN_CLOSING_MS) return null
        return ((o.distanceM - delayS * (c + cNow) / 2f) / cNow).coerceAtLeast(0f)
    }

    companion object {
        const val A200_DELAY_S = 1f
        /** Quem vai cruzar a sua frente a mais que isto do centro (m) passa ao lado. */
        const val PASS_M = 1.6f
        const val MIN_EGO_KMH = 20f
        const val MIN_GAP_KMH = 40f
        const val GAP_INFO_S = 1.0f
        const val GAP_ATTENTION_S = 0.5f
        const val MIN_CLOSING_MS = 1f
        const val UP_FRAMES = 2
        const val DOWN_MS = 800L
        const val COOLDOWN_MS = 3000L
        /** Quem gosta de andar colado não ouve o mesmo aviso a cada instante. */
        const val CLOSE_COOLDOWN_MS = 20_000L

        fun rawLevel(leftS: Float?, s: Sensitivity): FcwLevel {
            val t = leftS?.times(s.factor) ?: return FcwLevel.NONE
            return when {
                t < 0.8f -> FcwLevel.CRITICAL
                t < 1.5f -> FcwLevel.ATTENTION
                t < 2.5f -> FcwLevel.INFO
                else -> FcwLevel.NONE
            }
        }
    }
}
