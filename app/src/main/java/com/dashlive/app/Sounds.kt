package com.dashlive.app

import android.content.Context
import com.dashlive.app.adas.AdasAlert
import com.dashlive.app.adas.AdasConfig
import com.dashlive.app.adas.FcwLevel
import com.dashlive.app.adas.LdwLevel

/**
 * Todo som do app passa por aqui: os bipes ([AdasAlert]) e, se estiver ligada nos Ajustes, a voz ([Speaker]).
 * Colisão e saída de faixa são sempre bipe, na hora, e calam a voz: uma frase demora mais do que há de tempo.
 */
class Sounds(context: Context, private val config: AdasConfig, onNoVoice: () -> Unit) {
    private val beeps = AdasAlert(context)
    private val voice = Speaker(context, onNoVoice)

    /** Acompanha o ajuste da voz: abre antes do primeiro aviso, fecha se foi desligada. */
    fun prepare() { if (config.voice) voice.prepare() else voice.close() }

    fun collision(level: FcwLevel) {
        voice.hush()
        beeps.play(level, config.volume)
    }

    fun lane(level: LdwLevel) {
        voice.hush()
        beeps.playLdw(level, config.volume)
    }

    fun play(c: Cue) {
        if (config.voice && c.phrase != null && voice.say(c.phrase, config.volume)) return
        beeps.play(c.beep, config.volume)
    }

    /** O aviso de radar como vai sair com estes ajustes, ainda não guardados (botão dos Ajustes). */
    fun example(spoken: Boolean, volume: Int) {
        if (!spoken) { beeps.play(Beep.RADAR, volume); return }
        voice.prepare { voice.say("Radar em 300 metros, limite 60", volume) }
    }

    fun close() {
        voice.close()
        beeps.release()
    }
}
