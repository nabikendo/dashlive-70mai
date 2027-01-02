package com.dashlive.app

import kotlin.math.cos

/**
 * Onde o carro está no mapa e o que vem à frente: rua, limite de velocidade, radar, curva, semáforo e
 * lombada. Puro (sem Android e sem 3D), testado em `RouteTrackerTest`.
 *
 * Fica fora da cena 3D de propósito: antes quem andava no mapa era o desenho, então no estilo "sobre o
 * vídeo" (com o 3D parado) o limite e o radar ficavam congelados no último lugar visto em 3D, e o app
 * seguia apitando por um limite antigo. Agora quem precisa chama [advance]; o tempo é contado desde a
 * última chamada, então a cena 3D (a cada quadro) e o laço de detecção podem chamar juntos.
 *
 * O relógio (nanos) é o dos quadros da tela: `SystemClock.uptimeMillis()` em nanossegundos.
 */
class RouteTracker {
    /** Ruas em volta do carro; null = ainda sem mapa. */
    var map: OsmMap? = null
        private set

    /** Trecho da rua em que o carro está, para desenhar; muda de objeto cada vez que é refeito. */
    var corridor: OsmMap.Corridor? = null
        private set

    /** Onde o carro está no [corridor] (m): anda com a velocidade e o GPS corrige. */
    var carS = 0f
        private set

    /** O que se sabe da rua agora; null = sem rua encaixada ou sem posição recente (não avisa nada velho). */
    var info: Info? = null
        private set

    /** Teste: posição de mentira que anda sozinha (sem GPS, a posição nunca fica velha). */
    var simulated = false

    /** A rua do carro e o que vem à frente na rota, com as distâncias a partir do carro. */
    class Info(
        val street: String,
        /** Faixas no seu sentido. */
        val lanes: Int,
        /** Limite de velocidade da rua (km/h), ou null se o mapa não diz. */
        val limitKmh: Int?,
        /** Curvas, em ordem de distância. */
        val turns: List<OsmMap.Turn>,
        /** Radar, semáforo, lombada... em ordem de distância. */
        val points: List<OsmMap.Ahead>,
    ) {
        /** Distância (m) até o radar mais perto, ou null. */
        val radarM: Float? get() = points.firstOrNull { it.kind == OsmMap.PointKind.RADAR }?.dist

        /** "Rua Tal • 2 faixas". */
        val streetText: String get() = "$street • $lanes faixa" + (if (lanes > 1) "s" else "")

        /** "curva à direita em 120 m • radar em 280 m", ou null se não há nada. */
        val aheadText: String? get() = OsmMap.describe(turns.firstOrNull(), points)
    }

    /** Trecho mais comprido que o do desenho: o radar a 300 m tem de caber nele. */
    private var ahead: OsmMap.Corridor? = null
    private var needMatch = false
    private var fixLat = 0.0
    private var fixLon = 0.0
    private var fixBearing: Float? = null
    private var hasFix = false
    private var newFix = false
    private var fixAt = 0L
    /** A última posição ainda vale? Falso depois de [pause], até chegar uma nova. */
    private var trusted = false
    private var lastAt = 0L
    private var aheadAt = 0L
    private val p = FloatArray(3)

    /** Ruas novas em volta: a posição de agora é encaixada nelas na próxima chamada de [advance]. */
    fun setMap(m: OsmMap) {
        // o carro andou desde a última posição do GPS: parte de onde ele está, não de onde estava
        val here = carLatLon()
        val dir = corridor?.let { it.at(carS, p); p[2] }
        map = m
        corridor = null
        ahead = null
        carS = 0f
        if (here != null) {
            fixLat = here.first; fixLon = here.second
            if (fixBearing == null) fixBearing = dir
            hasFix = true
        }
        needMatch = true
    }

    /** Posição do GPS; [bearingDeg] = rumo em graus do norte (null parado). */
    fun onLocation(lat: Double, lon: Double, bearingDeg: Float?, nowNanos: Long) {
        fixLat = lat; fixLon = lon
        fixBearing = bearingDeg?.let { Math.toRadians(it.toDouble()).toFloat() }
        hasFix = true
        newFix = true
        fixAt = nowNanos
        trusted = true
    }

    /** O app foi para trás: o desenho fica, mas nada é avisado até chegar uma posição nova. */
    fun pause() {
        trusted = false
        info = null
    }

    /** Esquece onde o carro está (fim de uma reprodução): a rua volta com a próxima posição. */
    fun forget() {
        pause()
        hasFix = false
        newFix = false
        needMatch = false
        corridor = null
        ahead = null
        carS = 0f
    }

    /** Encaixa o GPS na rua, anda [speedMs] m/s desde a última chamada e atualiza [info]. */
    fun advance(nowNanos: Long, speedMs: Float) {
        val dt = if (lastAt == 0L) 0f else ((nowNanos - lastAt) / 1e9f).coerceIn(0f, MAX_STEP_S)
        if (nowNanos > lastAt) lastAt = nowNanos
        val m = map ?: return
        if (hasFix && (newFix || needMatch)) snap(m, speedMs)
        val c = corridor ?: run { info = null; return }
        carS = (carS + speedMs * dt).coerceAtMost(c.end - 1f)
        // longe do começo ou perto do fim do trecho: refaz a partir de onde o carro está. Perto do fim,
        // só depois de andar um pouco: num cruzamento em T ou rua sem saída o trecho acaba ali mesmo, e
        // refazer sem parar remontava a malha 3D inteira a cada quadro
        if (carS > REBUILD_M || (carS > c.end - 120f && carS > REBUILD_END_M)) {
            c.at(carS, p)
            m.match(p[0], p[1], p[2], 8f)?.let { follow(m, it) }
        }
        if (!simulated && (!trusted || nowNanos - fixAt > STALE_NANOS)) { info = null; return }
        val cur = info
        if (cur == null || nowNanos - aheadAt >= AHEAD_NANOS) {
            aheadAt = nowNanos
            info = look(m)
        }
    }

    /** Encaixa a posição do GPS: corrige o lugar no trecho ou, se saiu dele, procura a rua de novo. */
    private fun snap(m: OsmMap, speedMs: Float) {
        m.toXY(fixLat, fixLon, p)
        val x = p[0]; val y = p[1]
        val c = corridor
        var rematch = needMatch || c == null
        if (!rematch && c != null) {
            val (s, d) = c.project(x, y)
            c.at(s, p)
            val b = fixBearing
            if (d > 20f || (b != null && speedMs > 3f && OsmMap.angleDiff(b, p[2]) > 0.9f)) rematch = true
            else carS += (s - carS) * 0.35f // o GPS corrige o "andar sozinho"
        }
        if (rematch) {
            val mt = m.match(x, y, fixBearing)
            if (mt != null) follow(m, mt) else { corridor = null; ahead = null; info = null }
        }
        newFix = false
        needMatch = false
    }

    private fun follow(m: OsmMap, mt: OsmMap.Match) {
        corridor = m.corridor(mt)
        ahead = m.corridor(mt, ahead = WARN_M + REBUILD_M + 30f, behind = 10f)
        carS = 0f
        info = null // a rua pode ter mudado: recalcula já
    }

    private fun look(m: OsmMap): Info? {
        val c = ahead ?: return null
        val seg = c.segAt(carS)
        val w = c.segWay[seg]
        return Info(
            street = w.tags["name"] ?: w.tags["ref"] ?: "rua sem nome",
            lanes = c.lanesAhead(seg),
            limitKmh = SpeedLimit.of(w.tags, c.segRev[seg]),
            turns = m.turns(c, within = WARN_M, from = carS),
            points = m.nextPoints(c, within = WARN_M, from = carS),
        )
    }

    /** Latitude/longitude de onde o carro está no trecho; null sem rua encaixada. */
    fun carLatLon(): Pair<Double, Double>? {
        val m = map ?: return null
        val c = corridor ?: return null
        c.at(carS, p)
        val lat = m.refLat + p[1] / OsmMap.M_PER_DEG_LAT
        val lon = m.refLon + p[0] / (cos(Math.toRadians(m.refLat)) * OsmMap.M_PER_DEG_LON)
        return lat to lon
    }

    companion object {
        /** Até onde procura radar, semáforo e lombada (m). */
        const val WARN_M = 300f
        /** O trecho é refeito depois de andar isto (m): a malha 3D é montada em volta do começo dele. */
        private const val REBUILD_M = 90f
        /** Perto do fim do trecho, refaz só depois de andar isto (m). */
        private const val REBUILD_END_M = 30f
        /** Sem posição nova por este tempo, a rua e o limite deixam de valer (30 s). */
        private const val STALE_NANOS = 30_000_000_000L
        /** O que vem à frente é recalculado 4 vezes por segundo. */
        private const val AHEAD_NANOS = 250_000_000L
        /** Passo máximo entre duas chamadas (s): app parado não faz o carro pular. */
        private const val MAX_STEP_S = 1f
    }
}
