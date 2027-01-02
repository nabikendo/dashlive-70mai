package com.dashlive.app

import kotlin.math.roundToInt

/** Aviso grande no alto da Estrada. [urgent] = pede para reduzir agora. */
data class Notice(val kind: Kind, val title: String, val detail: String? = null, val urgent: Boolean = false) {
    enum class Kind { LEAD_MOVED, STOP, ENGINE, BATTERY, FUEL, RADAR, OVER_LIMIT, CURVE_LEFT, CURVE_RIGHT, BUMP }
}

/** O som de um aviso: com a voz ligada, a frase; sem ela (ou sem [phrase]), o bipe. */
class Cue(val beep: Beep, val phrase: String?)

enum class Beep { LIMIT, RADAR, LEAD_MOVED, CAR }

/**
 * Escolhe o que avisar: um aviso grande por vez, do mais ao menos importante, e os sons que começam agora.
 * O aviso de colisão e o de faixa passam na frente de todos estes (ver `AdasOverlayView`). Puro, testado em
 * `RoadNoticesTest`.
 */
class RoadNotices {
    /** [notice] = o que mostrar agora (null = nada); [cues] = o que tocar, uma vez só. */
    class Now(val notice: Notice?, val cues: List<Cue>)

    private val speedAlarm = SpeedAlarm()
    private val radarAlarm = RadarAlarm()
    private val leadMoved = LeadMoved()
    private var movedUntil = 0L
    private var overUntil = 0L
    private var car: Notice? = null
    private var carUntil = 0L
    private var curving = false

    /** Aviso do carro (motor, bateria, tanque): fica uns segundos na tela. */
    fun show(carNotice: Notice, nowMs: Long) { car = carNotice; carUntil = nowMs + CAR_MS }

    /** Passou do limite (com a folga) e ainda não voltou para dentro dele. */
    val overLimit: Boolean get() = speedAlarm.count > 0

    /**
     * [road] = a rua e o que vem à frente; [leadM] = distância do carro da frente, null se não há ou se esse
     * aviso está desligado; [stopSign] = há uma placa de PARE perto.
     */
    fun update(nowMs: Long, speedKmh: Float?, road: RouteTracker.Info?, leadM: Float?, stopSign: Boolean): Now {
        val cues = ArrayList<Cue>()
        val limit = road?.limitKmh
        if (radarAlarm.update(road?.radarM)) {
            cues += Cue(Beep.RADAR, "Radar em ${spoken(road!!.radarM!!)} metros" + (limit?.let { ", limite $it" } ?: ""))
        }
        if (speedAlarm.update(nowMs, speedKmh, limit)) {
            // a voz fala na primeira vez; enquanto continuar acima, só o bipe
            val first = speedAlarm.count == 1
            if (first) overUntil = nowMs + OVER_MS
            cues += Cue(Beep.LIMIT, if (first) "Acima do limite de $limit" else null)
        }
        if (leadMoved.update(nowMs, speedKmh, leadM)) {
            movedUntil = nowMs + MOVED_MS
            cues += Cue(Beep.LEAD_MOVED, MOVED)
        }
        if (speedKmh != null && speedKmh > MOVED_STOP_KMH) movedUntil = 0L

        val mps = (speedKmh ?: 0f) / 3.6f
        val curve = curve(mps, road?.turns.orEmpty())
        val stopped = speedKmh != null && speedKmh <= LeadMoved.STOPPED_KMH
        val notice = when {
            nowMs < movedUntil -> Notice(Notice.Kind.LEAD_MOVED, MOVED)
            stopSign && !stopped -> Notice(Notice.Kind.STOP, "PARE", "placa à frente", urgent = true)
            nowMs < carUntil -> car
            road?.radarM != null -> Notice(
                Notice.Kind.RADAR, "Radar em ${OsmMap.tens(road.radarM!!)} m", limit?.let { "Limite $it km/h" }, urgent = overLimit,
            )
            overLimit && nowMs < overUntil -> Notice(Notice.Kind.OVER_LIMIT, "Acima do limite", "Máximo $limit km/h", urgent = true)
            curve != null -> curve
            else -> bump(mps, road)
        }
        return Now(notice, cues)
    }

    /** A primeira curva perto que seja fechada para a velocidade de agora: m/s² para o lado = v² ÷ raio. */
    private fun curve(mps: Float, turns: List<OsmMap.Turn>): Notice? {
        fun side(t: OsmMap.Turn) = mps * mps / t.radiusM
        val t = if (mps < MIN_MPS) null else turns.firstOrNull { it.dist <= maxOf(50f, 7f * mps) && side(it) >= if (curving) 1.6f else 2f }
        curving = t != null
        if (t == null) return null
        val tight = side(t) > 3.5f
        return Notice(
            if (t.right) Notice.Kind.CURVE_RIGHT else Notice.Kind.CURVE_LEFT,
            (if (tight) "Curva fechada à " else "Curva à ") + if (t.right) "direita" else "esquerda",
            if (t.dist >= 10f) "em ${OsmMap.tens(t.dist)} m" else null, urgent = tight,
        )
    }

    private fun bump(mps: Float, road: RouteTracker.Info?): Notice? {
        val d = road?.points?.firstOrNull { it.kind == OsmMap.PointKind.BUMP }?.dist ?: return null
        return if (mps < MIN_MPS || d > maxOf(40f, 6f * mps)) null else Notice(Notice.Kind.BUMP, "Lombada em ${OsmMap.tens(d)} m")
    }

    companion object {
        private const val MOVED = "O carro da frente andou"
        private const val MOVED_MS = 5000L
        /** Você também andou: o aviso já cumpriu o papel. */
        private const val MOVED_STOP_KMH = 5f
        private const val OVER_MS = 6000L
        private const val CAR_MS = 10_000L
        /** Curva e lombada só interessam andando (25 km/h). */
        private const val MIN_MPS = 7f

        /** Falado: de 50 em 50 m; perto, de 10 em 10. */
        private fun spoken(m: Float) = if (m < 100f) OsmMap.tens(m) else (m / 50f).roundToInt() * 50
    }
}
