package com.dashlive.app

import kotlin.math.atan
import kotlin.random.Random

/**
 * Trânsito de mentira visto pela lente da A200, para os testes do rastreador e do aviso de colisão:
 * diz onde a caixa de um objeto aparece na imagem. [noisePx] = tremor de cada lado da caixa; no detector de
 * verdade é ~0,8 px no quadro inteiro e ~0,35 px no zoom.
 */
internal class Traffic(seed: Int = 1, private val noisePx: Float = 0f, private val horizon: Float = RoadTracker.HORIZON) {
    val lens = Lens(640, 360)
    private val rnd = Random(seed)
    // soma de três sorteios: quase um sino, com desvio de noisePx
    private fun noise() = (rnd.nextFloat() + rnd.nextFloat() + rnd.nextFloat() - 1.5f) * 2f * noisePx

    /** [z] metros à frente, [x] para o lado (direita +), [w]×[h] metros. */
    fun see(kind: Kind, z: Float, x: Float = 0f, w: Float = 1.8f, h: Float = kind.heightM, score: Float = 0.8f): Seen {
        val px = lens.focalPx / z
        val base = horizon * lens.frameH + RoadTracker.CAMERA_HEIGHT_M * px
        fun col(m: Float) = lens.frameW / 2f + atan(m / z) * lens.focalPx
        return Seen(
            kind, score,
            (col(x - w / 2) + noise()) / lens.frameW, (base - h * px + noise()) / lens.frameH,
            (col(x + w / 2) + noise()) / lens.frameW, (base + noise()) / lens.frameH,
        )
    }
}
