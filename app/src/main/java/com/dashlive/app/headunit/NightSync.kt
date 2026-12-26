package com.dashlive.app.headunit

/**
 * Decide quando mandar o Android Auto clarear ou escurecer junto com o DashLive. O comando GRAVA o tema
 * nos ajustes do Open Headunit, então: só com o Android Auto conectado, só quando muda, e volta para
 * "auto" ao sair (senão ele ficaria preso no dia ou na noite). Kotlin puro, testado em NightSyncTest.
 */
class NightSync {
    private var sent: String? = null

    /** Comando a mandar agora (`day`, `night` ou `auto`), ou null se não há nada a mudar. */
    fun update(enabled: Boolean, connected: Boolean, night: Boolean): String? {
        if (!enabled || !connected) return release()
        val want = if (night) "night" else "day"
        if (want == sent) return null
        sent = want
        return want
    }

    /** Devolve o controle ao Open Headunit; null se o DashLive não tinha mudado nada. */
    fun release(): String? {
        if (sent == null) return null
        sent = null
        return "auto"
    }

    companion object {
        /** Sol abaixo disto (graus): farol aceso já conta como noite (fim de tarde, amanhecer). */
        private const val DUSK_DEG = 10.0

        /**
         * É noite para o Android Auto? [day] = o DashLive está no modo dia. O farol sozinho não basta:
         * de dia ele é obrigatório em rodovia de pista simples, por isso só conta com o sol baixo
         * ([sunDeg] = altura do sol; null = posição desconhecida, o farol não conta).
         */
        fun isNight(day: Boolean, headlights: Boolean, sunDeg: Double?): Boolean =
            !day || (headlights && sunDeg != null && sunDeg < DUSK_DEG)
    }
}
