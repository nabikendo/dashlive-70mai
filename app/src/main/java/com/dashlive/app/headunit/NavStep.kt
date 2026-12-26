package com.dashlive.app.headunit

import kotlin.math.roundToInt

/**
 * Próxima manobra da navegação do Android Auto (Maps, Waze…), recebida do Open Headunit.
 * Kotlin puro, testado em NavStepTest.
 */
data class NavStep(
    val kind: Kind,
    val side: Side,
    /** Metros até a manobra; null = não informado. */
    val distanceM: Int?,
    /** Rua depois da manobra ("" = não informada). */
    val road: String,
    /** Texto do Open Headunit, usado quando o tipo da manobra é desconhecido. */
    val fallback: String,
    /** Saída da rotatória; null = não informada. */
    val exit: Int?,
    /** Metros até o destino; null = não informado. */
    val totalM: Int?,
    /** Hora de chegada como o app de navegação escreve ("" = não informada). */
    val eta: String,
    /** Quando chegou (relógio do aparelho desde que ligou, ms). */
    val atMs: Long,
) {
    /** [code] = valor na mensagem do Android Auto (NextTurnDetail.NextEvent). */
    enum class Kind(val code: Int) {
        UNKNOWN(0), DEPART(1), NAME_CHANGE(2), SLIGHT_TURN(3), TURN(4), SHARP_TURN(5), U_TURN(6),
        ON_RAMP(7), OFF_RAMP(8), FORK(9), MERGE(10), ROUNDABOUT_ENTER(11), ROUNDABOUT_EXIT(12),
        ROUNDABOUT(13), STRAIGHT(14), FERRY_BOAT(16), FERRY_TRAIN(17), DESTINATION(19);

        companion object {
            fun of(code: Int) = values().firstOrNull { it.code == code } ?: UNKNOWN
        }
    }

    enum class Side { LEFT, RIGHT, NONE }

    /** O que fazer, em português e curto (cabe no cartão): "Vire à direita", "Na rotatória, 2ª saída"… */
    val instruction: String
        get() {
            val at = when (side) { Side.LEFT -> " à esquerda"; Side.RIGHT -> " à direita"; Side.NONE -> "" }
            val turn = side != Side.NONE
            return when (kind) {
                Kind.UNKNOWN -> fallback.ifBlank { "Siga a rota" }
                Kind.DEPART -> "Comece o trajeto"
                Kind.NAME_CHANGE -> "Continue em frente"
                Kind.SLIGHT_TURN -> if (turn) "Curva leve$at" else "Curva leve"
                Kind.TURN -> if (turn) "Vire$at" else "Vire"
                Kind.SHARP_TURN -> if (turn) "Curva fechada$at" else "Curva fechada"
                Kind.U_TURN -> "Faça o retorno$at"
                Kind.ON_RAMP -> "Pegue o acesso$at"
                Kind.OFF_RAMP -> "Pegue a saída$at"
                Kind.FORK -> if (turn) "Mantenha-se$at" else "Bifurcação à frente"
                Kind.MERGE -> "Entre na via"
                Kind.ROUNDABOUT_ENTER, Kind.ROUNDABOUT ->
                    if (exit != null) "Na rotatória, ${exit}ª saída" else "Entre na rotatória"
                Kind.ROUNDABOUT_EXIT -> "Saia da rotatória"
                Kind.STRAIGHT -> if (turn) "Mantenha-se$at" else "Siga em frente"
                Kind.FERRY_BOAT, Kind.FERRY_TRAIN -> "Pegue a balsa"
                Kind.DESTINATION -> if (turn) "Destino$at" else "Chegada ao destino"
            }
        }

    /**
     * Quanto a rota vira na manobra, em graus (direita +), para curvar a faixa azul; 0 = não curva
     * (em frente, rotatória, lado não informado…). O ângulo é o típico do tipo de manobra: o Android
     * Auto só informa o exato em rotatórias.
     */
    val bendDeg: Float
        get() {
            val deg = when (kind) {
                Kind.SLIGHT_TURN -> 40f
                Kind.TURN -> 90f
                Kind.SHARP_TURN -> 130f
                Kind.U_TURN -> 180f
                Kind.ON_RAMP, Kind.OFF_RAMP -> 30f
                Kind.FORK, Kind.STRAIGHT -> 20f
                else -> 0f
            }
            return when (side) { Side.LEFT -> -deg; Side.RIGHT -> deg; Side.NONE -> 0f }
        }

    /** "200 m", "1,2 km" ou "agora"; "" sem distância. */
    val distanceText: String get() = distanceM?.let { if (it < NOW_M) "agora" else distance(it) } ?: ""

    /** "Chegada 18:42 • 12 km", o que houver; "" sem nada. */
    val arrivalText: String
        get() = listOfNotNull(
            eta.takeIf { it.isNotBlank() }?.let { "Chegada $it" },
            totalM?.let { distance(it) },
        ).joinToString(" • ")

    /**
     * Dado velho: andando, a distância muda o tempo todo, então [MOVING_MS] sem notícia quer dizer que
     * a navegação ou a conexão parou. Parado (semáforo), a manobra continua valendo por mais tempo.
     */
    fun expired(nowMs: Long, speedKmh: Float?): Boolean {
        val age = nowMs - atMs
        return age > STILL_MS || (age > MOVING_MS && (speedKmh ?: 0f) > 10f)
    }

    companion object {
        private const val NOW_M = 15
        private const val MOVING_MS = 30_000L
        private const val STILL_MS = 5 * 60_000L

        /**
         * Monta o passo com os valores da mensagem; null = navegação encerrada (o Open Headunit avisa
         * o fim com uma mensagem vazia: sem tipo, sem ruas e sem distância).
         */
        fun of(
            type: Int, side: Int, distanceM: Int, road: String?, currentRoad: String?, actionText: String?,
            exit: Int, totalM: Int, eta: String?, atMs: Long,
        ): NavStep? {
            val kind = Kind.of(type)
            val to = clean(road)
            if (kind == Kind.UNKNOWN && to.isEmpty() && clean(currentRoad).isEmpty() && distanceM < 0) return null
            return NavStep(
                kind = kind,
                side = when (side) { 1 -> Side.LEFT; 2 -> Side.RIGHT; else -> Side.NONE },
                distanceM = distanceM.takeIf { it >= 0 },
                road = to,
                fallback = clean(actionText),
                exit = exit.takeIf { it in 1..20 },
                totalM = totalM.takeIf { it >= 0 },
                eta = clean(eta).take(16),
                atMs = atMs,
            )
        }

        /** O texto vem de outro app: uma linha só e tamanho limitado. */
        private fun clean(s: String?) = s.orEmpty().replace(Regex("\\s+"), " ").trim().take(80)

        fun distance(m: Int): String {
            val tens = (m / 10f).roundToInt() * 10
            return when {
                tens < 1000 -> "$tens m"
                m < 9950 -> "${(m / 100f).roundToInt().let { "${it / 10},${it % 10}" }} km"
                else -> "${(m / 1000f).roundToInt()} km"
            }
        }
    }
}
