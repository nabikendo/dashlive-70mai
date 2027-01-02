package com.dashlive.app

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.ExecutorService

/**
 * A lente que a câmera mostra: a escolhida em Câmeras ([chosenRear]), a de ré enquanto a seta está ligada
 * ou as duas se revezando ([alternating]). Testado em `LensControlTest`. Só na thread da tela.
 *
 * A A200 manda um vídeo só, e a imagem da outra lente aparece na tela um pouco depois do comando (a troca
 * mais o atraso da transmissão). Nesse meio tempo o quadro pode ser de qualquer uma das duas: [rearFrame]
 * diz de qual é, e [frontSure] é o que os avisos de colisão e de faixa precisam saber.
 *
 * [command] devolve o pedido HTTP a fazer em [worker] (uma fila só, para dois pedidos seguidos nunca
 * chegarem trocados); [onSwitch] avisa que a lente vai mudar.
 */
internal class LensControl(
    private val prefs: SharedPreferences,
    private val worker: ExecutorService,
    private val command: (rear: Boolean) -> (() -> Boolean),
    private val onSwitch: () -> Unit,
) {
    /** Próprio: a tela limpa o dela ao sair do app, e uma resposta da câmera não pode se perder. */
    private val handler = Handler(Looper.getMainLooper())

    /** Lente escolhida em Câmeras (fica salva). */
    var chosenRear: Boolean
        get() = prefs.getBoolean("rearLens", false)
        private set(v) = prefs.edit().putBoolean("rearLens", v).apply()
    /** Frontal e traseira se revezam a cada [altSeconds] s (fica salvo). */
    var alternating: Boolean
        get() = prefs.getBoolean("altLens", false)
        private set(v) = prefs.edit().putBoolean("altLens", v).apply()
    var altSeconds: Int
        get() = prefs.getInt("altSeconds", 5)
        private set(v) = prefs.edit().putInt("altSeconds", v).apply()
    /** Câmera de ré quando a seta liga, e quantos segundos ela fica depois de apagar (Ajustes). */
    private val autoRear: Boolean get() = prefs.getBoolean("autoRear", false)
    private val autoRearHold: Int get() = prefs.getInt("autoRearHold", 3)

    /** A fonte é a A200? Com a câmera do celular ou um endereço próprio não há lente para trocar. */
    var available = true
        set(on) { field = on; if (!on) handler.removeCallbacks(altTick) }
    /** A câmera disse que a traseira está ligada nela; sem isso não vai para ela sozinho. */
    var rearConnected = true
        set(on) { if (field != on) { field = on; sync() } }

    private var running = false
    private var altPhase = false
    private var turning = false
    private var reversing = false

    /** Lente que deveria estar na tela agora. */
    val rear: Boolean
        get() = when {
            !available -> false
            running && reversing && rearConnected -> true
            running && alternating -> altPhase && rearConnected
            else -> chosenRear
        }

    /** Lente que a câmera tem de verdade, pelo que ela respondeu; null = ainda não se sabe. */
    private var shown: Boolean? = null
    /** O último pedido falhou: pode ou não ter trocado, até a câmera dizer. */
    private var doubt = false
    /** Lente do último pedido, respondido ou não. */
    private var requested: Boolean? = null
    private var before: Boolean? = null
    private var sentAt = 0L
    private var settledAt = 0L
    private var inFlight = 0
    private var requests = 0

    private val settled: Boolean
        get() = inFlight == 0 && !doubt && SystemClock.elapsedRealtime() >= settledAt

    /** O quadro na tela agora é da traseira? null = acabou de trocar, pode ser de qualquer uma. */
    val rearFrame: Boolean?
        get() = when {
            !available -> false
            settled -> shown ?: rear
            SystemClock.elapsedRealtime() < sentAt + STILL_OLD_MS -> before
            doubt && inFlight == 0 -> shown
            else -> null
        }

    /** O quadro na tela é com certeza da frente: só assim vale para colisão e saída de faixa. */
    val frontSure: Boolean get() = !available || (settled && !rear && shown != true)

    private val altTick = object : Runnable {
        override fun run() {
            altPhase = !altPhase
            sync()
            handler.postDelayed(this, altSeconds * 1000L)
        }
    }
    private val reverseOff = Runnable { reversing = false; sync() }

    private fun restartAlternation() {
        altPhase = chosenRear
        handler.removeCallbacks(altTick)
        if (running && alternating && available) handler.postDelayed(altTick, altSeconds * 1000L)
    }

    /** O vídeo vai (re)começar: manda a lente certa, retoma o revezamento e chama [done] em seguida. */
    fun start(done: () -> Unit) {
        running = true
        restartAlternation()
        shown = null // o app oficial pode ter deixado a câmera na outra lente: manda sempre
        send(rear, done)
    }

    /** O vídeo parou. A câmera guarda a última lente: deixa nela a escolhida em Câmeras. */
    fun stop() {
        running = false
        reversing = false
        turning = false
        handler.removeCallbacks(altTick)
        handler.removeCallbacks(reverseOff)
        sync()
    }

    fun close() {
        stop()
        available = false
        worker.shutdown()
    }

    fun choose(rear: Boolean) {
        alternating = false
        chosenRear = rear
        restartAlternation()
        sync()
    }

    fun alternate(seconds: Int) {
        altSeconds = seconds
        alternating = true
        restartAlternation()
        sync()
    }

    /** Seta do carro (OBD2): com "câmera de ré na seta" ligado, mostra a traseira enquanto ela pisca. */
    fun onTurnSignal(active: Boolean) {
        if (turning == active) return
        turning = active
        handler.removeCallbacks(reverseOff)
        if (active && autoRear) { reversing = true; sync() }
        else if (reversing) handler.postDelayed(reverseOff, autoRearHold * 1000L)
    }

    /** "Câmera de ré na seta" mudou nos Ajustes. */
    fun onAutoRearChanged() {
        if (!autoRear && reversing) { handler.removeCallbacks(reverseOff); reverseOff.run() }
    }

    /** Marca para [onCameraState]: pegar ANTES de perguntar à câmera. */
    fun stamp(): Int = if (inFlight == 0) requests else -1

    /** A câmera contou qual lente está ativa; corrige se for outra. Pedido feito no meio = não vale. */
    fun onCameraState(rearActive: Boolean, stamp: Int) {
        if (!available || stamp != requests || inFlight > 0) return
        shown = rearActive
        doubt = false
        if (rearConnected || !rear) sync() // sem traseira ligada não há para o que trocar
    }

    /** Manda a lente se a câmera não está nela (nem indo para ela). */
    private fun sync() {
        val heading = if (inFlight > 0) requested else shown
        if (heading != null && heading != rear) send(rear) {}
    }

    private fun send(rear: Boolean, done: () -> Unit) {
        if (!available) { done(); return }
        before = if (inFlight > 0) null else shown
        requested = rear
        sentAt = SystemClock.elapsedRealtime()
        requests++
        inFlight++
        val job = command(rear)
        worker.execute {
            val ok = job()
            handler.post {
                inFlight--
                doubt = !ok && shown != null
                // sem resposta na primeira vez supõe que deu certo; depois fica com o que se sabia
                if (ok || shown == null) shown = rear
                settledAt = SystemClock.elapsedRealtime() + SETTLE_MS
                done()
            }
        }
        onSwitch()
    }

    companion object {
        /** A câmera leva ~0,4 s para trocar e o vídeo chega com até ~1,2 s de atraso. */
        const val SETTLE_MS = 1800L
        /** Logo depois do comando a imagem na tela ainda é a da lente de antes. */
        const val STILL_OLD_MS = 800L
    }
}
