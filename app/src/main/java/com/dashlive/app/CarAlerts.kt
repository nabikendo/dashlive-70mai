package com.dashlive.app

import com.dashlive.app.Notice.Kind
import java.util.Locale

/**
 * Vigia os valores do OBD2: motor quente, bateria e tanque. Cada aviso sai uma vez e só se repete depois de o valor
 * voltar ao normal; o de motor muito quente, a cada minuto. Um valor ruim precisa durar: o adaptador lê de 10 em
 * 10 s, e a partida derruba a tensão por um instante. Puro, testado em `CarAlertsTest`.
 *
 * Limites: no Ka 1.5, donos medem de 98 a 105 °C em uso normal. A tensão que o ELM327 mede erra uns 0,2 V, então os
 * limites da bateria têm folga.
 */
class CarAlerts {
    class Alert(val notice: Notice, val cue: Cue)

    /** Uma condição que dura [holdMs] dispara uma vez; só rearma quando [ok] volta (e, com [repeatMs], repete). */
    private class Watch(private val holdMs: Long, private val repeatMs: Long = Long.MAX_VALUE) {
        private var since: Long? = null
        private var firedAt: Long? = null

        fun update(nowMs: Long, bad: Boolean, ok: Boolean): Boolean {
            if (ok) firedAt = null
            if (!bad) { since = null; return false }
            val from = since ?: nowMs.also { since = it }
            if (nowMs - from < holdMs || firedAt?.let { nowMs - it < repeatMs } == true) return false
            firedAt = nowMs
            return true
        }
    }

    private val veryHot = Watch(SLOW_MS, repeatMs = 60_000)
    private val hot = Watch(SLOW_MS)
    private val noCharge = Watch(60_000)
    private val weak = Watch(SLOW_MS)
    private val fuel = Watch(60_000) // curva e ladeira balançam o combustível

    /** Estado de agora, para as cores do cartão. */
    var engineHot = false
        private set
    var batteryLow = false
        private set
    var fuelLow = false
        private set

    fun update(nowMs: Long, d: ObdManager.Data): List<Alert> {
        val out = ArrayList<Alert>()
        val t = d.coolant
        engineHot = t != null && t >= if (engineHot) COOL_C else HOT_C
        val veryHotNow = veryHot.update(nowMs, bad = t != null && t >= VERY_HOT_C, ok = t != null && t < HOT_C)
        // o de "quente" não sai junto com o de "muito quente"
        val hotNow = hot.update(nowMs, bad = t != null && t >= HOT_C, ok = t != null && t < COOL_C)
        if (veryHotNow) out += Alert(
            Notice(Kind.ENGINE, "Motor muito quente: $t °C", "Pare em lugar seguro e desligue", urgent = true),
            Cue(Beep.CAR, "Motor muito quente. Pare em lugar seguro e desligue o motor"),
        ) else if (hotNow) out += Alert(
            Notice(Kind.ENGINE, "Motor quente: $t °C", "Se passar de $VERY_HOT_C °C, pare", urgent = true), Cue(Beep.CAR, "Motor quente: $t graus"),
        )

        val v = d.volts
        val running = (d.rpm ?: 0) > 500
        val notCharging = v != null && running && v < CHARGING_V
        val flat = v != null && !running && v < WEAK_V
        batteryLow = notCharging || flat
        if (noCharge.update(nowMs, bad = notCharging, ok = v != null && running && v > CHARGING_V + 0.5f)) out += Alert(
            Notice(Kind.BATTERY, "Bateria não está carregando", "${volts(v!!)} V com o motor ligado", urgent = true), Cue(Beep.CAR, "A bateria não está carregando"),
        )
        if (weak.update(nowMs, bad = flat, ok = v != null && (running || v > WEAK_V + 0.4f))) out += Alert(
            Notice(Kind.BATTERY, "Bateria fraca: ${volts(v!!)} V", "Pode não dar partida"), Cue(Beep.CAR, "Bateria fraca: ${volts(v)} volts"),
        )

        val f = d.fuel
        fuelLow = f != null && f <= LOW_FUEL
        if (fuel.update(nowMs, bad = fuelLow, ok = f != null && f >= LOW_FUEL + 8)) out += Alert(
            Notice(Kind.FUEL, "Tanque baixo: $f%"), Cue(Beep.CAR, "Tanque baixo: $f por cento"),
        )
        return out
    }

    private fun volts(v: Float) = String.format(Locale.forLanguageTag("pt-BR"), "%.1f", v)

    companion object {
        private const val HOT_C = 110
        private const val VERY_HOT_C = 116
        /** Esfriou: o próximo aquecimento avisa de novo. */
        private const val COOL_C = 105
        /** Com o motor ligado, menos que isto = o alternador não carrega. */
        private const val CHARGING_V = 12.3f
        /** Com o motor desligado, menos que isto = pode não dar partida. */
        private const val WEAK_V = 11.8f
        private const val LOW_FUEL = 12
        /** Tempo para duas leituras dos valores lentos. */
        private const val SLOW_MS = 15_000L
    }
}
