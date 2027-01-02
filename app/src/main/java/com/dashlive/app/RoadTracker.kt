package com.dashlive.app

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sign
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Onde o detector olhou nesta passada: o quadro inteiro ou só um pedaço do centro, ampliado ([size] = fração
 * da largura e da altura). O modelo reduz tudo para 320×320: no quadro inteiro um carro a 25 m vira um borrão.
 * Medido em vídeo de trânsito reduzido para 640×360 (KITTI), carros vistos: quadro inteiro 67% a 15–20 m e
 * 4% a 26–35 m; [CENTER] 71% a 26–35 m; [FAR] 86% a 42–50 m.
 */
enum class Look(val size: Float) { FULL(1f), CENTER(0.5f), FAR(0.25f) }

/** Pedaço do quadro, em frações de 0 a 1. */
class Region(val l: Float, val t: Float, val r: Float, val b: Float) {
    companion object { val ALL = Region(0f, 0f, 1f, 1f) }
}

/**
 * Lente da câmera: transforma a caixa da imagem em metros. A da A200 tem 130° na horizontal e segue bem
 * o modelo olho de peixe equidistante (ângulo = px do centro / f). [focalPx] em px do quadro [frameW]×[frameH].
 */
class Lens(val frameW: Int, val frameH: Int, focalPx: Float = 0f) {
    /** 0 = o padrão da A200. */
    val focalPx = if (focalPx > 0f) focalPx else defaultFocal(frameW)

    /** Distância de algo com [heightM] de altura que ocupa [hFrac] da altura do quadro. */
    fun distance(heightM: Float, hFrac: Float) = heightM * focalPx / (hFrac * frameH)

    /** Ângulo para o lado (rad, direita +) da coluna [cx] (fração da largura). */
    fun angle(cx: Float) = ((cx - 0.5f) * frameW / focalPx).coerceIn(-1.4f, 1.4f)

    /** Deslocamento lateral (m, direita +) de algo a [d] metros na coluna [cx]. */
    fun lateral(cx: Float, d: Float) = d * tan(angle(cx))

    companion object {
        /** Campo de visão horizontal da 70mai A200. */
        const val FOV_DEG = 130f

        /** f (px) da lente equidistante: (w/2) / (meio campo em radianos). 640 px → ~282. */
        fun defaultFocal(frameW: Int) = (frameW / 2f) / Math.toRadians(FOV_DEG / 2.0).toFloat()
    }
}

/**
 * Objeto acompanhado entre quadros, com a distância. É o mesmo para o aviso de colisão e para o desenho
 * da Estrada: o número na tela é um só. Não muda depois de criado (pode ir para a thread da tela).
 */
class Tracked(
    /** Número fixo enquanto o objeto existir. */
    val id: Int, val kind: Kind,
    val l: Float, val t: Float, val r: Float, val b: Float,
    /** Distância (m) e deslocamento para o lado (m, direita +) no momento da imagem. */
    val distanceM: Float, val lateralM: Float,
    /** Quantos m/s a distância diminui (negativo = se afasta); null = ainda não dá para saber. */
    val closingMs: Float? = null,
    /** Erro provável de [closingMs] (m/s). */
    val closingErrMs: Float = 0f,
    /** Mantendo o movimento, a que distância do centro do seu carro ele passa (m); null = não se sabe. */
    val passesAtM: Float? = null,
    val blinkL: Boolean = false, val blinkR: Boolean = false,
    /** Vem de frente, na outra mão. */
    val oncoming: Boolean = false,
    /** Visto vezes suficientes para não ser um engano do detector. */
    val confirmed: Boolean = true,
    /** Confirmado e grande o bastante para ser desenhado. */
    val shown: Boolean = true,
    /** Continua lá: foi visto numa das duas últimas passadas que podiam vê-lo. */
    val current: Boolean = true,
) {
    /** É um veículo na frente do seu carro, no seu caminho e no mesmo sentido: pode ser o "carro da frente". */
    val inPath: Boolean get() = kind.motor && !oncoming && abs(lateralM) < RoadTracker.EGO_HALF_M
}

/**
 * Mede se um objeto está crescendo na imagem, ou seja, chegando perto. A taxa de crescimento da altura
 * da caixa é 1 ÷ tempo até bater, sem precisar saber o tamanho real do objeto nem a lente. Olha o último
 * segundo inteiro: entre dois quadros seguidos o tremor da caixa (~1 px) é maior que o movimento. As
 * caixas do quadro inteiro e do centro ampliado diferem um pouco, então só se comparam iguais com iguais.
 */
internal class Approach {
    private class Sample(val t: Long, val lnH: Float, val angle: Float, val look: Look)
    private val q = ArrayDeque<Sample>()

    /** Crescimento por segundo (1/tempo até bater) no meio da janela; null = poucas imagens ainda. */
    var rate: Float? = null; private set
    /** Erro provável de [rate]. */
    var rateErr = 0f; private set
    /** Quanto o objeto anda para o lado na imagem (rad/s). */
    var angleRate = 0f; private set
    /** Há quanto tempo (s) foi o meio da janela. */
    var lagS = 0f; private set
    /** Altura da caixa agora, sem o tremor (px). */
    var heightPx = 0f; private set

    fun add(tMs: Long, hPx: Float, angle: Float, look: Look) {
        while (q.isNotEmpty() && tMs - q.first().t > WINDOW_MS) q.removeFirst()
        q.addLast(Sample(tMs, ln(hPx), angle, look))
        var sxx = 0f; var sxy = 0f; var sxa = 0f; var sumT = 0f; var n = 0
        for (k in Look.values()) {
            val g = q.filter { it.look == k }
            if (g.size < 2) continue
            val mt = g.map { (it.t - tMs) / 1000f }.average().toFloat()
            val my = g.map { it.lnH }.average().toFloat()
            val ma = g.map { it.angle }.average().toFloat()
            for (s in g) {
                val t = (s.t - tMs) / 1000f
                sxx += (t - mt) * (t - mt); sxy += (t - mt) * (s.lnH - my); sxa += (t - mt) * (s.angle - ma)
                sumT += t; n++
            }
        }
        if (n >= MIN_SAMPLES && sxx >= MIN_SPREAD) {
            val b = sxy / sxx
            rate = b
            angleRate = sxa / sxx
            lagS = -sumT / n
            // tremor da caixa (~0,8 px) dividido pelo quanto a janela espalha as medidas no tempo
            rateErr = NOISE_PX / hPx / sqrt(sxx)
            heightPx = exp(q.map { it.lnH - b * (it.t - tMs) / 1000f }.average().toFloat())
        } else {
            rate = null
            heightPx = exp(q.map { it.lnH }.average().toFloat())
        }
    }

    companion object {
        const val WINDOW_MS = 1000L
        private const val MIN_SAMPLES = 4
        /** Soma dos quadrados dos tempos (s²): 4 imagens em 0,3 s já bastam. */
        private const val MIN_SPREAD = 0.04f
        private const val NOISE_PX = 0.8f
    }
}

/**
 * Acompanha veículos e pessoas entre quadros. Kotlin puro (testado em RoadTrackerTest).
 *
 * - O detector alterna o quadro inteiro e o centro ampliado ([next]). Quem some numa passada que não teria
 *   como vê-lo (um carro longe no quadro inteiro, um pedestre ao lado no recorte) não conta como perdido.
 * - Distância pela altura da caixa. "Caminhão" e "ônibus" vão de picape a carreta: a altura deles sai da
 *   distância até o chão, medida pela câmera.
 * - "Vem de frente": chega mais depressa do que o seu carro anda. À noite vale também a cor das luzes
 *   ([Oncoming]); de dia, lataria clara e reflexo passavam por farol em metade dos carros.
 */
internal class RoadTracker(private val cameraHeightM: Float = CAMERA_HEIGHT_M) {
    private class Track(val id: Int, val person: Boolean) {
        var l = 0f; var t = 0f; var r = 0f; var b = 0f
        var d = 0f; var x = 0f
        var hits = 0; var bigHits = 0; var missed = 0
        var seenAt = 0L
        val votes = FloatArray(Kind.values().size)
        var kind = Kind.CAR
        var tallM = 0f
        val approach = Approach()
        val ambL = BlinkDetector(); val ambR = BlinkDetector()
        var comes = 0
    }

    private val tracks = ArrayList<Track>()
    private var lastId = 0

    /** Linha do horizonte (fração da altura). Aprende com os carros, porque depende de como a câmera foi fixada. */
    var horizon = HORIZON; private set

    private var last = Look.FULL
    private var fast = false

    /** Onde olhar agora: o quadro inteiro, uma vez sim, outra não, e o zoom conforme a velocidade (km/h). */
    fun next(kmh: Float?): Look {
        fast = (kmh ?: 0f) >= if (fast) 25f else 30f
        last = if (last != Look.FULL) Look.FULL else if (fast) Look.FAR else Look.CENTER
        return last
    }

    /** O pedaço do quadro de [look]: no centro, com a linha do horizonte um pouco acima do meio. */
    fun region(look: Look): Region {
        if (look == Look.FULL) return Region.ALL
        val s = look.size
        val top = (horizon + 0.028f - s / 2f).coerceIn(0f, 1f - s)
        return Region(0.5f - s / 2f, top, 0.5f + s / 2f, top + s)
    }

    fun reset() = tracks.clear()

    /**
     * Uma passada do detector. [egoMs] = velocidade do seu carro no momento da imagem (m/s; null = não se
     * sabe); [night] = está escuro de verdade.
     */
    fun update(seen: List<Seen>, look: Look, lens: Lens, nowMs: Long, egoMs: Float?, night: Boolean): List<Tracked> {
        val zoom = region(look)
        val dets = usable(seen, look, zoom)
        val pick = TrackMatch.assign(Array(dets.size) { i -> DoubleArray(tracks.size) { j -> cost(tracks[j], dets[i], lens, nowMs) } })
        val before = tracks.toList()
        val matched = HashSet<Track>()
        for ((i, s) in dets.withIndex()) {
            val t = if (pick[i] >= 0) before[pick[i]] else Track(++lastId, s.kind == Kind.PERSON).also { tracks += it }
            matched += t
            see(t, s, look, lens, nowMs, egoMs, night)
        }
        for (t in before) if (t !in matched && expected(t, look, lens, zoom)) t.missed++
        tracks.removeAll { t ->
            TrackRules.dead(t.hits, t.missed) || nowMs - t.seenAt > if (TrackRules.confirmed(t.hits)) MAX_AGE_MS else MAX_AGE_NEW_MS
        }
        return tracks.map { output(it, nowMs) }
    }

    /** Tira caixas cortadas pela borda do recorte e a segunda caixa do mesmo veículo (carro + caminhão). */
    private fun usable(seen: List<Seen>, look: Look, zoom: Region): List<Seen> {
        val out = ArrayList<Seen>(seen.size)
        for (s in seen.sortedByDescending { it.score }) {
            if (s.b - s.t <= 0f || s.r - s.l <= 0f) continue
            if (look != Look.FULL && (s.l < zoom.l + EDGE || s.r > zoom.r - EDGE || s.t < zoom.t + EDGE || s.b > zoom.b - EDGE)) continue
            if (out.any { family(it.kind) == family(s.kind) && TrackMatch.iou(it.l, it.t, it.r, it.b, s.l, s.t, s.r, s.b) > SAME_IOU }) continue
            out += s
        }
        return out
    }

    /**
     * Quanto custa dizer que a caixa [s] é o objeto [t]. Compara na imagem, com a posição e o tamanho que ele
     * deveria ter agora: o carro que vem na outra mão não pode "virar" o que está longe à sua frente, senão
     * parece que o da frente se aproxima a 100 km/h.
     */
    private fun cost(t: Track, s: Seen, lens: Lens, nowMs: Long): Double {
        if (family(s.kind) != family(t.kind)) return TrackMatch.FORBID
        val dt = (nowMs - t.seenAt) / 1000f
        val grow = exp((t.approach.rate ?: 0f) * dt)
        val move = (if (t.approach.rate != null) t.approach.angleRate else 0f) * dt * lens.focalPx / lens.frameW
        val width = ((t.r - t.l) * grow + s.r - s.l) / 2f
        val aside = abs((s.l + s.r - t.l - t.r) / 2f - move) / width
        val size = abs(ln((s.b - s.t) / ((t.b - t.t) * grow)))
        // a folga cresce com o tempo sem vê-lo, e é maior enquanto não há medida de movimento
        val slack = dt.coerceAtMost(0.4f) * if (t.approach.rate == null) 1.2f else 0.5f
        return TrackMatch.GATE * maxOf(aside / (ASIDE + 1.5f * slack), size / (SIZE + slack)).toDouble()
    }

    private fun see(t: Track, s: Seen, look: Look, lens: Lens, nowMs: Long, egoMs: Float?, night: Boolean) {
        t.l = s.l; t.t = s.t; t.r = s.r; t.b = s.b
        t.hits++; if (!s.small) t.bigHits++
        t.missed = 0
        t.seenAt = nowMs
        for (k in t.votes.indices) t.votes[k] *= 0.9f
        t.votes[s.kind.ordinal] += s.score
        t.kind = Kind.values()[t.votes.indices.maxByOrNull { t.votes[it] }!!]

        val hPx = (s.b - s.t) * lens.frameH
        val angle = lens.angle((s.l + s.r) / 2f)
        t.approach.add(nowMs, hPx, angle, look)
        t.tallM = height(t, s, lens)
        t.d = t.tallM * lens.focalPx / t.approach.heightPx
        t.x = t.d * tan(angle)

        // vem de frente: chega bem mais depressa do que você anda (um carro parado chega na sua velocidade)
        val c = closing(t)
        val comes = (c != null && egoMs != null && c - 1.5f * err(t) > egoMs * 1.2f + 3f) || (night && s.oncoming)
        t.comes = (t.comes + if (comes) 1 else -1).coerceIn(0, 4)
        t.ambL.add(nowMs, s.ambL); t.ambR.add(nowMs, s.ambR)

        // um carro comum mostra onde está o horizonte: a base dele fica abaixo na proporção câmera/altura do carro
        if (t.kind == Kind.CAR && t.hits >= 3 && hPx >= 20f && abs(angle) < 0.5f) {
            val line = s.b - cameraHeightM / Kind.CAR.heightM * (s.b - s.t)
            horizon = (horizon + sign(line - horizon) * HORIZON_STEP).coerceIn(0.30f, 0.62f)
        }
    }

    /** Altura real (m) usada na distância. */
    private fun height(t: Track, s: Seen, lens: Lens): Float {
        val below = (s.b - horizon) * lens.frameH
        val range = when (t.kind) {
            Kind.TRUCK -> 1.7f..3.4f // picape a baú
            Kind.BUS -> 2.3f..3.4f   // van a ônibus
            Kind.CAR -> if (below >= CAR_BELOW_PX) CAR_MIN_M..CAR_MAX_M else return if (t.tallM in CAR_MIN_M..CAR_MAX_M) t.tallM else t.kind.heightM
            else -> return t.kind.heightM
        }
        val now = if (below < 3f) t.kind.heightM else cameraHeightM * (s.b - s.t) * lens.frameH / below
        val h = now.coerceIn(range)
        return if (t.tallM in range) t.tallM + (h - t.tallM) * 0.15f else h
    }

    /** Velocidade de aproximação (m/s) no fim da janela: a taxa é do meio dela. */
    private fun closing(t: Track): Float? {
        val b = t.approach.rate ?: return null
        return b * t.d / (1f - (b * t.approach.lagS).coerceAtMost(0.7f))
    }

    private fun err(t: Track) = t.approach.rateErr * t.d

    /** Esta passada teria como ver o objeto? */
    private fun expected(t: Track, look: Look, lens: Lens, zoom: Region): Boolean {
        val m = 2 * EDGE
        if (look != Look.FULL) return t.l > zoom.l + m && t.r < zoom.r - m && t.t > zoom.t + m && t.b < zoom.b - m
        // um carro longe, no centro, é do zoom
        return (t.b - t.t) * lens.frameH >= FULL_MIN_PX || abs((t.l + t.r) / 2f - 0.5f) > Look.CENTER.size / 2f
    }

    private fun output(t: Track, nowMs: Long): Tracked {
        val c = closing(t)
        // quem não foi visto nesta passada continua andando como vinha
        val d = (t.d - (c ?: 0f) * (nowMs - t.seenAt) / 1000f).coerceAtLeast(1f)
        // picape e van pequena têm a altura de um carro: um "caminhão" de 1,8 m é desenhado como carro
        val kind = if (t.tallM < BIG_M && (t.kind == Kind.TRUCK || t.kind == Kind.BUS)) Kind.CAR else t.kind
        // passa a D²·(rad/s)/aproximação do centro (zero = vem direto para você), com D do meio da janela
        val side = if (c != null && c > 0.5f) (t.d + c * t.approach.lagS).let { it * it * t.approach.angleRate / c } else null
        return Tracked(
            t.id, kind, t.l, t.t, t.r, t.b, d, t.x, c, err(t), side,
            t.ambL.blinking(nowMs), t.ambR.blinking(nowMs), t.comes >= 2,
            confirmed = TrackRules.confirmed(t.hits), shown = TrackRules.confirmed(t.bigHits), current = t.missed <= 1,
        )
    }

    companion object {
        /** Horizonte antes de ver qualquer carro. */
        const val HORIZON = 0.45f
        /** Altura da câmera no para-brisa de um carro comum (m). */
        const val CAMERA_HEIGHT_M = 1.3f
        /** Meia largura da faixa do seu carro (m): meia faixa de 3,5 m e uma folga. Quem está aqui é o da frente. */
        const val EGO_HALF_M = 1.8f
        private const val BIG_M = 2.4f
        private const val EDGE = 0.006f
        private const val SAME_IOU = 0.6
        /** Quanto a caixa pode estar fora do lugar previsto (em larguras dela) e do tamanho previsto (ln da razão). */
        private const val ASIDE = 0.35f
        private const val SIZE = 0.22f
        /** "Carro" vai do baixo ao furgão. Só se mede a altura com a base bem abaixo do horizonte (até ~24 m). */
        private const val CAR_MIN_M = 1.35f
        private const val CAR_MAX_M = 2.3f
        private const val CAR_BELOW_PX = 15f
        /** Abaixo disto (px) o quadro inteiro costuma não ver o objeto. */
        private const val FULL_MIN_PX = 20f
        private const val MAX_AGE_MS = 1200L
        private const val MAX_AGE_NEW_MS = 700L
        private const val HORIZON_STEP = 0.00015f

        /** Carro, caminhão e ônibus se confundem; moto e bicicleta também. */
        private fun family(k: Kind) = when (k) {
            Kind.CAR, Kind.TRUCK, Kind.BUS -> 0
            Kind.MOTORCYCLE, Kind.BICYCLE -> 1
            Kind.PERSON -> 2
        }
    }
}
