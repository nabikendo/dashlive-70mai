package com.dashlive.app

import com.dashlive.app.adas.LanePoly
import com.dashlive.app.adas.LaneSides
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin

/**
 * Cena de mentira para conferir a Estrada e os avisos sem trânsito na frente da câmera. Só no build de
 * teste (`adb shell am start ... --ez roadDemo true`). [t] = segundos.
 */
internal object DemoScene {
    val LENS = Lens(640, 360)

    /** O que o detector veria de um objeto a [z] metros, [x] para o lado (direita +), com [w]×[h] metros. */
    fun at(kind: Kind, x: Float, z: Float, w: Float, h: Float = kind.heightM): Seen {
        val px = LENS.focalPx / z
        val base = RoadTracker.HORIZON + RoadTracker.CAMERA_HEIGHT_M * px / LENS.frameH
        fun col(m: Float) = 0.5f + atan(m / z) * LENS.focalPx / LENS.frameW
        return Seen(kind, 0.9f, col(x - w / 2f), base - h * px / LENS.frameH, col(x + w / 2f), base)
    }

    fun objects(t: Float): List<Seen> {
        val amber = if ((t / 0.37f).toInt() % 2 == 0) 0.08f else 0.005f // pisca: acende e apaga a cada ~0,37 s
        val wave = sin(t * 0.6f)
        // ultrapassagem: um carro na faixa da esquerda vem da frente, passa por você e some atrás
        // (a cada 16 s); na última parte ele "volta" para a sua faixa com o pisca ligado
        val ph = (t % 16f) / 16f
        // começa atrás do caminhão (z 26) para não sobrepor; depois de passar (ph 0,45 a 0,65) volta para a sua faixa
        val passZ = 18f - 22f * ph
        val lane = -3.5f + 3.7f * ((ph - 0.45f) / 0.2f).coerceIn(0f, 1f)
        // carro vindo de frente na faixa da esquerda (faróis brancos): aparece a 40 m e chega até você (a cada 9 s)
        val oncomingZ = 40f - 36f * (t % 9f) / 9f
        return listOfNotNull(
            if (passZ > 2f) at(Kind.CAR, lane, passZ, 1.8f).apply { ambR = if (ph > 0.45f) amber else 0.005f } else null,
            if (oncomingZ > 4f) at(Kind.CAR, -3.4f, oncomingZ, 1.8f).apply { oncoming = true } else null,
            at(Kind.CAR, 0.2f, 14f + 4f * wave, 1.8f),
            at(Kind.TRUCK, -3.6f, 26f, 2.5f, 3.4f),
            at(Kind.CAR, 3.4f, 9f - 2f * wave, 1.8f).apply { ambR = amber }, // "dá seta para a direita"
            at(Kind.BUS, 3.7f, 38f, 2.5f, 3.1f),
            at(Kind.MOTORCYCLE, -5.2f, 11f + 3f * wave, 0.8f), // no acostamento, fora da faixa do carro que passa
            at(Kind.PERSON, 6.6f, 7f, 0.6f),
        )
    }

    /**
     * Faixas de mentira num quadro de 480×270; a cada 10 s o carro vai saindo pela direita (ponto de
     * fuga para a esquerda = virado para a direita) e volta.
     */
    fun lanes(t: Float): LaneSides {
        val ph = (t % 10f) / 10f
        val shift = -110f * sin(Math.PI * ph).toFloat()
        val xv = 240f - 45f * cos(Math.PI * ph).toFloat()
        fun line(x0: Float): LanePoly {
            val k = (x0 - xv) / (270f - 120f)
            return LanePoly(0f, k, xv - k * 120f, 150f, 250f, 40)
        }
        return LaneSides(480, 270, line(130f + shift), line(350f + shift))
    }
}
