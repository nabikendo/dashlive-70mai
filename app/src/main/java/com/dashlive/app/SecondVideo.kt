package com.dashlive.app

import android.app.Activity
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import android.view.View
import com.dashlive.app.databinding.ActivityMainBinding

/**
 * Segunda câmera ao lado: DESLIGADA de vez (23/11/2026). A A200 manda um vídeo por vez — com duas sessões,
 * uma fica sem imagem —, então a opção saiu dos Ajustes. O código do 2º vídeo fica parado aqui.
 */
internal class SecondVideo(
    private val a: Activity,
    private val b: ActivityMainBinding,
    private val handler: Handler,
    private val source: CameraSource,
) {
    val enabled = false

    private var player: NativePlayer? = null
    private var surface: Surface? = null
    private var w = 0
    private var h = 0
    /** Quedas da câmera principal com a segunda ligada (horários), para detectar câmera de um vídeo só. */
    private val drops = ArrayDeque<Long>()

    init {
        b.rearLabel.text = CameraSource.nameOf(source.rearPath)
        b.rearTexture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { if (player == null) start() }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = fit()
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                player?.stop()
                player = null
                surface?.release()
                surface = null
                return true
            }
        }
        b.rearTexture.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fit() }
    }

    /** Entra um instante depois da principal, para ela abrir primeiro. */
    fun startLater() { handler.postAtTime({ start() }, TOKEN, SystemClock.uptimeMillis() + 1200) }

    private fun start() {
        stop()
        b.rearCard.visibility = if (enabled) View.VISIBLE else View.GONE
        if (!enabled) return
        val st = b.rearTexture.surfaceTexture
        if (!b.rearTexture.isAvailable || st == null) return // o listener reinicia quando ficar pronto
        b.rearOverlay.visibility = View.VISIBLE
        b.rearOverlay.text = "Conectando…"
        player = NativePlayer(
            surface ?: Surface(st).also { surface = it }, "rtsp://${source.address}:554${source.rearPath}",
            onSize = { nw, nh -> a.runOnUiThread { w = nw; h = nh; fit() } },
            onLive = { a.runOnUiThread { b.rearOverlay.visibility = View.GONE } },
            onError = { msg ->
                a.runOnUiThread {
                    stop()
                    b.rearOverlay.visibility = View.VISIBLE
                    b.rearOverlay.text = "Sem sinal desta câmera\n$msg"
                    handler.postAtTime({ start() }, TOKEN, SystemClock.uptimeMillis() + 5000)
                }
            },
        ).also { it.start() }
    }

    fun stop() {
        handler.removeCallbacksAndMessages(TOKEN)
        player?.stop()
        player = null
    }

    /**
     * A principal caiu. A A200 entrega um vídeo por vez: com a segunda câmera ligada, a sessão dela derruba a da
     * principal (que fica sem dados) e as duas caem em revezamento para sempre. Duas quedas em 1 minuto = true.
     */
    fun mainDropped(): Boolean {
        val now = SystemClock.uptimeMillis()
        drops.addLast(now)
        while (drops.isNotEmpty() && now - drops.first() > 60_000) drops.removeFirst()
        if (drops.size < 2) return false
        drops.clear()
        return true
    }

    private fun fit() = LiveVideo.fit(b.rearTexture, w, h)

    private companion object { val TOKEN = Any() }
}
