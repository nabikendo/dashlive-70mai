package com.dashlive.app.adas

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import com.dashlive.app.EgoSpeed
import com.dashlive.app.Tracked

/** O que a tela mostra do ADAS: aviso de colisão e de saída de faixa. */
class AdasState(val fcw: FcwResult, val ldw: LdwResult) {
    companion object { val NONE = AdasState(FcwResult.NONE, LdwResult.NONE) }
}

/**
 * ADAS: FCW (colisão) e LDW (saída de faixa). Não roda modelo de IA próprio:
 * - FCW recebe os objetos já acompanhados pelo RoadTracker, na MESMA thread do detector (`detectExec`).
 * - LDW usa o MESMO quadro (Bitmap 480×270 do TextureView) com a detecção de faixa sem modelo
 *   ([LaneFinder]): poucos ms, funciona em qualquer aparelho (o TwinLiteNet não deu 5 FPS no tablet).
 * Som na HandlerThread do [AdasAlert]; o resultado vai para a tela pelo [listener] (thread principal).
 * Criado no onCreate da MainActivity e fechado no onDestroy.
 */
class AdasEngine(context: Context, val config: AdasConfig) {
    private val fcw = FcwLogic()
    private val finder = LaneFinder()
    private val ldw = LdwLogic()
    private val alert = AdasAlert(context)

    /** Aviso de limite de velocidade (radar = false) ou de radar à frente (radar = true), com o volume do ADAS. */
    fun playSpeedAlert(radar: Boolean) = alert.playSpeed(config.volume, radar)
    private val main = Handler(Looper.getMainLooper())
    private var fcwActive = false
    private var ldwActive = false
    @Volatile private var lastFcw = FcwResult.NONE
    @Volatile private var lastLdw = LdwResult.NONE
    private var px = IntArray(0)

    /** Chamado na thread principal a cada quadro analisado (Estrada aberta: desenho; fora: futuro banner). */
    var listener: ((AdasState) -> Unit)? = null

    /**
     * FCW. Chamar SEMPRE na thread do detector. [ego] = velocidade do seu carro (desconhecida = não alerta);
     * [delayS] = atraso da imagem.
     */
    fun onObjects(objs: List<Tracked>, ego: EgoSpeed, delayS: Float, nowMs: Long) {
        if (!config.fcwOn) {
            if (fcwActive) { fcwActive = false; fcw.reset(); lastFcw = FcwResult.NONE; post() }
            return
        }
        fcwActive = true
        fcw.sensitivity = config.sensitivity
        fcw.delayS = delayS
        val r = fcw.update(objs, ego, nowMs)
        r.sound?.let { alert.play(it, config.volume) }
        lastFcw = r
        post()
    }

    /**
     * LDW, no mesmo quadro do detector (mesma thread). Copia só a parte de baixo da imagem.
     * [turnLeft]/[turnRight] = seta do carro pelo OBD (suprime o aviso para aquele lado).
     */
    fun onFrame(bmp: Bitmap, egoKmh: Float?, turnLeft: Boolean, turnRight: Boolean, nowMs: Long) {
        if (!config.ldwOn) {
            if (ldwActive) { ldwActive = false; ldw.reset(); finder.reset(); lastLdw = LdwResult.NONE; post() }
            return
        }
        ldwActive = true
        val w = bmp.width; val h = bmp.height
        val y0 = (LaneFinder.TOP * h).toInt().coerceIn(0, h - 1)
        val n = w * (h - y0)
        if (px.size != n) px = IntArray(n)
        bmp.getPixels(px, 0, w, 0, y0, w, h - y0)
        // calibração em px do vídeo (640) → px da imagem analisada
        val xOff = config.calibrationXOffset * w / 640f
        val lanes = finder.find(px, w, h, y0, w / 2f + xOff)
        applyLdw(lanes, xOff, egoKmh, turnLeft, turnRight, nowMs)
    }

    /** Demo (build de teste): faixas de mentira, sem câmera. */
    fun onDemoLanes(lanes: LaneSides, egoKmh: Float?, nowMs: Long) {
        if (!config.ldwOn) return
        ldwActive = true
        applyLdw(lanes, 0f, egoKmh, false, false, nowMs)
    }

    private fun applyLdw(lanes: LaneSides, xOff: Float, egoKmh: Float?, tl: Boolean, tr: Boolean, nowMs: Long) {
        ldw.sensitivity = config.sensitivity
        ldw.xOffsetPx = xOff
        val r = ldw.update(lanes, egoKmh, tl, tr, nowMs)
        r.sound?.let { alert.playLdw(it, config.volume) }
        lastLdw = r
        post()
    }

    /** Também na thread do detector (ex.: trocou de lente, desligou a detecção). */
    fun reset() {
        fcw.reset(); ldw.reset(); finder.reset()
        val was = fcwActive || ldwActive
        lastFcw = FcwResult.NONE; lastLdw = LdwResult.NONE
        if (was) post()
    }

    private fun post() {
        val s = AdasState(lastFcw, lastLdw)
        main.post { listener?.invoke(s) }
    }

    fun close() {
        listener = null
        alert.release()
    }
}
