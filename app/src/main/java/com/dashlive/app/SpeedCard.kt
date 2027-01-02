package com.dashlive.app

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import java.util.Locale
import kotlin.math.roundToInt

/**
 * O cartão do painel da Estrada, embaixo à esquerda: sua velocidade, o carro da frente em segundos e a placa do
 * limite; embaixo, a rua e o que vem à frente. Passou do limite = velocidade em vermelho. [dp] = pixels por dp.
 */
internal class SpeedCard(private val dp: Float) {
    var speedKmh: Float? = null
    var limitKmh: Int? = null
    var over = false
    var gap: GapMeter.Gap? = null
    /** Primeira linha: a rua (ou a situação do mapa). */
    var street: String? = null
    /** Segunda linha: o que vem à frente. */
    var ahead: String? = null

    /** Onde o cartão foi desenhado. */
    val rect = RectF()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    fun draw(cv: Canvas, left: Float, bottom: Float) {
        rect.set(left, bottom - HEIGHT * dp, left + WIDTH * dp, bottom)
        p.style = Paint.Style.FILL
        p.color = 0xD0121519.toInt()
        cv.drawRoundRect(rect, 18f * dp, 18f * dp, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = dp
        p.color = 0x33FFFFFF
        cv.drawRoundRect(rect, 18f * dp, 18f * dp, p)
        p.style = Paint.Style.FILL

        // parado, o GPS oscila entre 0 e 2 km/h: abaixo de 3 mostra 0
        val speed = speedKmh?.let { if (it < 3f) "0" else it.roundToInt().toString() } ?: "--"
        text(cv, speed, 16f, 48f, 44f, if (over) RED else WHITE, bold = true)
        text(cv, if (speedKmh == null) "sem GPS" else "km/h", 16f + p.measureText(speed) / dp + 6f, 48f, 13f, GRAY)
        gap?.let { g ->
            val s = g.seconds
            val color = when {
                s == null || s >= GapMeter.CLOSE_S -> WHITE
                s >= GapMeter.TOO_CLOSE_S -> AMBER
                else -> RED
            }
            text(cv, if (s != null) String.format(BR, "%.1f s", s) else "${g.meters} m", 148f, 38f, 27f, color, bold = true)
            text(cv, if (s != null) "${g.meters} m à frente" else "à frente", 148f, 56f, 12f, GRAY)
        }
        limitKmh?.let { sign(cv, rect.right - 40f * dp, rect.top + 38f * dp, 27f * dp, it) }
        val wide = WIDTH - 32f
        street?.let { text(cv, it, 16f, 82f, 13f, WHITE, maxW = wide) }
        ahead?.let { text(cv, it, 16f, 99f, 13f, GRAY, maxW = wide) }
    }

    /** Texto com a linha de base em ([x], [y]), em dp a partir do canto do cartão; não passa de [maxW]: corta com "…". */
    private fun text(cv: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, bold: Boolean = false, maxW: Float = 0f) {
        p.textAlign = Paint.Align.LEFT
        p.textSize = size * dp
        p.isFakeBoldText = bold
        p.color = color
        cv.drawText(if (maxW > 0f) fit(s, maxW * dp) else s, rect.left + x * dp, rect.top + y * dp, p)
    }

    private fun fit(s: String, maxPx: Float): String {
        if (p.measureText(s) <= maxPx) return s
        return s.take(p.breakText(s, true, maxPx - p.measureText("…"), null)).trimEnd(' ', '•') + "…"
    }

    /** A placa de limite de velocidade: círculo branco de borda vermelha. */
    private fun sign(cv: Canvas, cx: Float, cy: Float, r: Float, kmh: Int) {
        p.color = WHITE
        cv.drawCircle(cx, cy, r, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = r * 0.19f
        p.color = 0xFFD32F2F.toInt()
        cv.drawCircle(cx, cy, r - p.strokeWidth / 2f, p)
        p.style = Paint.Style.FILL
        p.textAlign = Paint.Align.CENTER
        p.isFakeBoldText = true
        p.color = 0xFF15181C.toInt()
        p.textSize = r * (if (kmh < 100) 0.95f else 0.74f)
        cv.drawText(kmh.toString(), cx, cy + p.textSize * 0.36f, p)
    }

    companion object {
        const val WIDTH = 300f
        const val HEIGHT = 110f
        private val BR = Locale.forLanguageTag("pt-BR")
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val GRAY = 0xB3FFFFFF.toInt()
        private const val AMBER = 0xFFFFC233.toInt()
        private const val RED = 0xFFFF6B5E.toInt()
    }
}
