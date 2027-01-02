package com.dashlive.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt

/**
 * A voz dos avisos, pelo sintetizador do próprio Android, em português. Prefere uma voz guardada no aparelho: no
 * Wi-Fi da câmera não há internet. Enquanto fala, a música abaixa. Usar na thread principal ([hush] em qualquer uma).
 */
class Speaker(private val context: Context, private val onNoVoice: () -> Unit) {
    private enum class State { OFF, OPENING, READY, MISSING }

    @Volatile private var tts: TextToSpeech? = null
    private var state = State.OFF
    private val audio = context.getSystemService(AudioManager::class.java)
    private val usage = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(usage).build()

    private var onReady: (() -> Unit)? = null
    /** Frases falando ou na fila. */
    private val pending = AtomicInteger()

    /** Abre a voz (leva um instante; sem isso a primeira frase sairia como bipe) e depois chama [then]. */
    fun prepare(then: (() -> Unit)? = null) {
        when (state) {
            State.READY -> { then?.invoke(); return }
            State.OPENING -> { onReady = then ?: onReady; return }
            State.MISSING -> if (then == null) return else close() // pedido de novo: pode ter instalado a voz agora
            State.OFF -> {}
        }
        onReady = then
        state = State.OPENING
        lateinit var t: TextToSpeech
        t = TextToSpeech(context.applicationContext) { status -> if (tts === t) onOpen(t, status) }
        tts = t
    }

    private fun onOpen(t: TextToSpeech, status: Int) {
        val ok = status == TextToSpeech.SUCCESS && runCatching { choosePortuguese(t) }.getOrDefault(false)
        state = if (ok) State.READY else State.MISSING
        if (!ok) { Log.i("DashLive", "voz em português indisponível"); onNoVoice(); return }
        t.setAudioAttributes(usage)
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) = release()
            override fun onStop(id: String?, interrupted: Boolean) = release()
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) = release()
            private fun release() { if (pending.decrementAndGet() <= 0) quiet() }
        })
        onReady?.invoke()
        onReady = null
    }

    private fun choosePortuguese(t: TextToSpeech): Boolean {
        fun iso3(l: Locale) = runCatching { l.isO3Language }.getOrDefault("")
        val offline = runCatching { t.voices }.getOrNull().orEmpty().filter {
            iso3(it.locale) == "por" && !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
        }.maxWithOrNull(compareBy<Voice>({ it.locale.country in listOf("BR", "BRA") }, { it.quality }))
        if (offline != null && t.setVoice(offline) == TextToSpeech.SUCCESS) return true
        return t.setLanguage(Locale.forLanguageTag("pt-BR")) >= TextToSpeech.LANG_AVAILABLE
    }

    /**
     * Fala [text] com [volume] de 0 a 100. false = não deu (ainda abrindo, sem voz em português, volume zero ou
     * aparelho no silencioso): quem chama toca o bipe.
     */
    fun say(text: String, volume: Int): Boolean {
        val t = tts
        if (t == null || state != State.READY || volume <= 0 || audio?.ringerMode == AudioManager.RINGER_MODE_SILENT) return false
        // o ouvido sente o volume pela raiz: sem ela, 60 de voz fica bem mais baixo que 60 de bipe
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, sqrt(volume / 100f)) }
        audio?.requestAudioFocus(focus)
        pending.incrementAndGet()
        return (t.speak(text, TextToSpeech.QUEUE_ADD, params, text) == TextToSpeech.SUCCESS).also { if (!it) quiet() }
    }

    /** Cala o que está falando e o que está na fila: um aviso de colisão não espera. */
    fun hush() {
        runCatching { tts?.stop() }
        quiet()
    }

    /** Não há mais nada a falar: a música volta ao volume dela. */
    private fun quiet() {
        pending.set(0)
        audio?.abandonAudioFocusRequest(focus)
    }

    fun close() {
        runCatching { tts?.shutdown() }
        tts = null
        onReady = null
        state = State.OFF
        quiet()
    }
}
