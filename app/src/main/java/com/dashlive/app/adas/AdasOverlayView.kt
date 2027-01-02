package com.dashlive.app.adas

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import com.dashlive.app.Kind
import com.dashlive.app.Notice
import com.dashlive.app.R
import com.dashlive.app.RoadView
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Os avisos desenhados por cima da Estrada. Fora dela esta View fica escondida e o aviso é só sonoro.
 *  - Faixa grande no alto, uma por vez: colisão, depois saída de faixa, depois a rua ([notice]: radar, curva...).
 *  - Colisão: "sobre o vídeo" também o retângulo no objeto (a distância dele já é escrita pela Estrada);
 *    crítico = borda vermelha pulsando.
 *  - Saída de faixa: "sobre o vídeo" desenha as faixas achadas (verde; âmbar/vermelho do lado da saída); em
 *    qualquer estilo, brilho pulsando na borda do lado da saída.
 *  - Janela flutuante ([small]): a mesma faixa, do tamanho que dá para ler ali.
 */
class AdasOverlayView @JvmOverloads constructor(c: Context, a: AttributeSet? = null) : View(c, a) {
    internal var state = AdasState.NONE
        private set
    /** O aviso da rua; aparece se não houver um de colisão ou de faixa. */
    internal var notice: Notice? = null
        set(v) { if (field != v) { field = v; invalidate() } }
    private var videoW = 640
    private var videoH = 360
    /** true = estilo "sobre o vídeo" (dá para desenhar caixas e faixas); false = cena 3D. */
    var overVideo = false
        set(v) { field = v; invalidate() }
    /** O app está numa janela flutuante: as letras seguem a altura dela. */
    var small = false
        set(v) { field = v; invalidate() }
    /** Distância que a Estrada mostra para o objeto deste número: o aviso e a cena dizem a mesma coisa. */
    var distanceOf: (Int) -> Float? = { null }

    private val dp = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFakeBoldText = true }
    private val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFakeBoldText = true }
    private val rect = RectF()
    private val path = Path()
    private val icons = HashMap<Int, Drawable>()

    /** Onde a faixa do aviso foi desenhada; vazio = nenhuma. */
    internal val bannerRect = RectF()

    init { setWillNotDraw(false) }

    fun setVideoSize(w: Int, h: Int) { if (w > 0 && h > 0) { videoW = w; videoH = h } }

    fun show(s: AdasState) {
        val old = state
        state = s
        // faixas mudam a cada quadro: redesenha quando há algo para mostrar ou quando algo sumiu
        if (s.fcw.level != FcwLevel.NONE || s.ldw.level != LdwLevel.NONE || (overVideo && s.ldw.lanes != null) ||
            old.fcw.level != FcwLevel.NONE || old.ldw.level != LdwLevel.NONE || old.ldw.lanes != null
        ) postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val pulse = 0.5f + 0.5f * sin(SystemClock.uptimeMillis() / 90.0).toFloat()
        val sc = RoadView.videoScale(videoW, videoH, w, h, true)
        val vw = videoW * sc; val vh = videoH * sc
        val ox = (w - vw) / 2f; val oy = (h - vh) / 2f

        val l = state.ldw
        val r = state.fcw
        val leaving = l.level != LdwLevel.NONE && l.side != 0
        if (overVideo) l.lanes?.let { drawLanes(canvas, it, l, ox, oy, vw, vh) }
        if (leaving) drawEdgeGlow(canvas, l, pulse, w, h)
        if (r.level != FcwLevel.NONE) {
            val color = colorOf(r.level)
            r.target?.obj?.takeIf { overVideo }?.let { o ->
                rect.set(ox + o.l * vw, oy + o.t * vh, ox + o.r * vw, oy + o.b * vh)
                stroke.color = color
                stroke.strokeWidth = 3f * dp
                canvas.drawRoundRect(rect, 6f * dp, 6f * dp, stroke)
            }
            if (r.level == FcwLevel.CRITICAL) {
                stroke.color = color
                stroke.alpha = (90 + 140 * pulse).toInt()
                val e = (if (small) 3f else 5f) * dp
                stroke.strokeWidth = 2 * e
                canvas.drawRect(e, e, w - e, h - e, stroke)
                stroke.alpha = 255
            }
        }

        bannerRect.setEmpty()
        when {
            r.level != FcwLevel.NONE -> collision(canvas, r, pulse)
            leaving -> banner(
                canvas, if (l.side < 0) R.drawable.ic_turn_left else R.drawable.ic_turn_right, "Saindo da faixa", null,
                colorOf(l.level), Color.WHITE, Color.WHITE,
            )
            else -> notice?.let { street(canvas, it) }
        }
        if (leaving || r.level == FcwLevel.CRITICAL) postInvalidateOnAnimation()
    }

    /** "Sobre o vídeo": as faixas achadas na imagem; a do lado da saída em destaque. */
    private fun drawLanes(canvas: Canvas, lanes: LaneSides, l: LdwResult, ox: Float, oy: Float, vw: Float, vh: Float) {
        for ((i, poly) in listOf(lanes.left, lanes.right).withIndex()) {
            poly ?: continue
            val sideOut = l.level != LdwLevel.NONE && l.side == (if (i == 0) -1 else 1)
            stroke.color = if (sideOut) colorOf(l.level) else Color.argb(170, 0x5C, 0xE0, 0x8A)
            stroke.strokeWidth = (if (sideOut) 7f else 4f) * dp
            path.reset()
            var y = poly.yMin
            var first = true
            while (y <= poly.yMax + 0.1f) {
                val sx = ox + poly.x(y) / lanes.w * vw
                val sy = oy + y / lanes.h * vh
                if (first) path.moveTo(sx, sy) else path.lineTo(sx, sy)
                first = false
                y += 4f
            }
            canvas.drawPath(path, stroke)
        }
    }

    /** Brilho pulsando na borda da tela do lado para onde o carro está saindo. */
    private fun drawEdgeGlow(canvas: Canvas, l: LdwResult, pulse: Float, w: Float, h: Float) {
        val gw = minOf(70f * dp, w / 6)
        val x0 = if (l.side < 0) 0f else w - gw
        fill.color = Color.WHITE
        fill.shader = LinearGradient(
            if (l.side < 0) 0f else w, 0f, if (l.side < 0) gw else w - gw, 0f,
            colorOf(l.level) and 0xFFFFFF or ((110 + 120 * pulse).toInt() shl 24), Color.TRANSPARENT, Shader.TileMode.CLAMP,
        )
        canvas.drawRect(x0, 0f, x0 + gw, h, fill)
        fill.shader = null
    }

    // ---------------------------------------------------------------- a faixa no alto

    private fun collision(canvas: Canvas, r: FcwResult, pulse: Float) {
        val (title, detail) = message(r, r.target?.let { distanceOf(it.obj.id) })
        val critical = r.level == FcwLevel.CRITICAL
        val ink = if (r.level == FcwLevel.INFO) INK else Color.WHITE
        val color = colorOf(r.level)
        banner(
            canvas, R.drawable.ic_notice_collision, title, detail,
            if (critical) color and 0xFFFFFF or ((185 + 70 * pulse).toInt() shl 24) else color, ink, ink, big = critical,
        )
    }

    private fun street(canvas: Canvas, n: Notice) {
        val icon = when (n.kind) {
            Notice.Kind.LEAD_MOVED -> R.drawable.ic_notice_go
            Notice.Kind.STOP -> R.drawable.ic_notice_stop
            Notice.Kind.ENGINE -> R.drawable.ic_notice_engine
            Notice.Kind.BATTERY -> R.drawable.ic_notice_battery
            Notice.Kind.FUEL -> R.drawable.ic_notice_fuel
            Notice.Kind.RADAR -> R.drawable.ic_notice_radar
            Notice.Kind.OVER_LIMIT -> R.drawable.ic_notice_limit
            Notice.Kind.CURVE_LEFT, Notice.Kind.CURVE_RIGHT -> R.drawable.ic_notice_curve
            Notice.Kind.BUMP -> R.drawable.ic_notice_bump
        }
        val tint = when {
            n.kind == Notice.Kind.STOP -> null // a placa tem as cores dela
            n.kind == Notice.Kind.LEAD_MOVED -> GREEN
            else -> AMBER
        }
        // escura, para não parecer o aviso de colisão; quando pede para reduzir, as letras ficam âmbar
        banner(canvas, icon, n.title, n.detail, INK and 0xFFFFFF or (0xE6 shl 24), if (n.urgent) AMBER else Color.WHITE, tint, mirror = n.kind == Notice.Kind.CURVE_LEFT)
    }

    /**
     * Faixa no alto, no meio, sempre no mesmo lugar: ícone, [title] grande e [detail] embaixo, para ler de relance.
     * [tint] = cor do ícone (null = as dele); [mirror] = ícone espelhado.
     */
    private fun banner(
        canvas: Canvas, icon: Int, title: String, detail: String?, background: Int, ink: Int, tint: Int?,
        big: Boolean = false, mirror: Boolean = false,
    ) {
        val u = when {
            small -> height / 280f
            height < LOW_SCREEN * dp -> 0.85f * dp // celular deitado: um pouco menor, para caber acima do painel
            else -> dp
        }
        titlePaint.textSize = (if (big) 46f else 34f) * u
        detailPaint.textSize = (if (big) 24f else 20f) * u
        val side = (if (big) 56f else 46f) * u
        val padX = 20f * u; val padY = 11f * u; val gap = 14f * u
        val room = minOf(width - (if (small) 16f else 32f) * dp, MAX_W * dp) - 2 * padX - side - gap
        // não cabe (tela estreita): as letras diminuem um pouco em vez de cortar o texto
        for (p in listOf(titlePaint to title, detailPaint to detail.orEmpty())) {
            val need = p.first.measureText(p.second)
            if (need > room) p.first.textSize *= room / need
        }
        val textW = maxOf(titlePaint.measureText(title), detail?.let(detailPaint::measureText) ?: 0f)
        val tf = titlePaint.fontMetrics; val df = detailPaint.fontMetrics
        val textH = (tf.descent - tf.ascent) + if (detail != null) df.descent - df.ascent else 0f
        val bw = 2 * padX + side + gap + textW
        val bh = maxOf(textH, side) + 2 * padY
        val left = (width - bw) / 2f; val top = (if (small) 8f else TOP) * dp
        bannerRect.set(left, top, left + bw, top + bh)
        fill.color = background
        val round = minOf(22f * dp, bh / 3)
        canvas.drawRoundRect(bannerRect, round, round, fill)

        val d = icons.getOrPut(icon) { context.getDrawable(icon)!!.mutate() }
        if (tint != null) d.setTint(tint) else d.setTintList(null)
        val ix = left + padX; val iy = bannerRect.centerY() - side / 2f
        canvas.save()
        canvas.translate(ix, iy)
        if (mirror) canvas.scale(-1f, 1f, side / 2f, 0f)
        d.setBounds(0, 0, side.toInt(), side.toInt())
        d.draw(canvas)
        canvas.restore()

        val tx = ix + side + gap
        val ty = bannerRect.centerY() - textH / 2f - tf.ascent
        titlePaint.color = ink
        canvas.drawText(title, tx, ty, titlePaint)
        if (detail != null) {
            detailPaint.color = ink
            canvas.drawText(detail, tx, ty + tf.descent - df.ascent, detailPaint)
        }
    }

    private fun colorOf(l: FcwLevel) = when (l) {
        FcwLevel.CRITICAL -> RED
        FcwLevel.ATTENTION -> Color.rgb(0xF0, 0x6A, 0x00)
        else -> Color.rgb(0xFF, 0xC4, 0x00)
    }

    private fun colorOf(l: LdwLevel) = if (l == LdwLevel.CRITICAL) RED else Color.rgb(0xF0, 0x8C, 0x00)

    companion object {
        /** A faixa fica logo abaixo das luzes do painel e não passa por cima dos cartões da direita (dp). */
        private const val TOP = 68f
        private const val MAX_W = 548f
        private const val LOW_SCREEN = 480f
        private val RED = Color.rgb(0xF0, 0x25, 0x25)
        private val AMBER = Color.rgb(0xFF, 0xC2, 0x33)
        private val GREEN = Color.rgb(0x34, 0xC7, 0x59)
        private val INK = Color.rgb(0x12, 0x15, 0x19)
        private val BR = Locale.forLanguageTag("pt-BR")

        /** O que a faixa do aviso de colisão diz: título e detalhe. [shownM] = a distância que a Estrada está mostrando. */
        internal fun message(r: FcwResult, shownM: Float?): Pair<String, String?> {
            val t = r.target
            val title = when {
                r.level == FcwLevel.CRITICAL -> "FREIE!"
                r.tooClose -> "Muito perto"
                r.level == FcwLevel.ATTENTION -> "Atenção"
                t?.obj?.kind == Kind.PERSON -> "Pessoa à frente"
                else -> "Veículo à frente"
            }
            if (t == null) return title to null
            val seconds = (if (r.tooClose) t.gapS else t.leftS)?.takeIf { it < 10f }
            return title to "${nameOf(t.obj.kind)} a ${(shownM ?: t.obj.distanceM).roundToInt()} m" +
                seconds?.let { String.format(BR, " • %.1f s", it) }.orEmpty()
        }

        private fun nameOf(k: Kind) = when (k) {
            Kind.CAR -> "carro"
            Kind.TRUCK -> "caminhão"
            Kind.BUS -> "ônibus"
            Kind.MOTORCYCLE -> "moto"
            Kind.BICYCLE -> "bicicleta"
            Kind.PERSON -> "pessoa"
        }
    }
}
