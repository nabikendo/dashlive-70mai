package com.dashlive.app

import android.os.Handler
import android.widget.TextView

/**
 * Com o vídeo da A200 ao vivo, pergunta a ela a cada 10 s se está gravando (vai para o selo "AO VIVO"), se a
 * traseira está ligada e qual lente está ativa: o app oficial, ou outro aparelho, pode ter trocado.
 */
internal class CameraState(
    private val handler: Handler,
    private val source: CameraSource,
    private val lens: LensControl,
    private val badge: TextView,
) {
    /** A traseira está ligada na câmera? null = não se sabe. */
    var rearConnected: Boolean? = null
        private set
    private var running = false

    fun start() {
        stop()
        if (!source.isA200) return
        running = true
        handler.post(tick)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(tick)
        show(null)
    }

    private val tick = object : Runnable {
        override fun run() {
            val ip = source.address
            val stamp = lens.stamp()
            Thread {
                val st = CameraApi.dvrState(ip)
                handler.post {
                    if (!running) return@post
                    show(st)
                    if (st != null) {
                        lens.rearConnected = st.rearConnected
                        lens.onCameraState(st.rearActive, stamp)
                    }
                }
            }.start()
            handler.postDelayed(this, 10_000L)
        }
    }

    private fun show(st: CameraApi.DvrState?) {
        rearConnected = st?.rearConnected
        badge.text = when {
            st == null -> "AO VIVO"
            !st.recording -> "AO VIVO • SEM GRAVAR"
            else -> "AO VIVO • REC"
        }
    }
}
