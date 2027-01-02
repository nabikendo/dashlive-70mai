package com.dashlive.app

import java.io.BufferedWriter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Um ponto da viagem gravada: tempo (ms desde o início), posição, velocidade (km/h) e rumo (graus). */
data class TripPoint(val t: Long, val lat: Double, val lon: Double, val speedKmh: Float?, val bearing: Float?)

/**
 * Viagens gravadas pela Estrada (uma linha por ponto, em CSV): `t_ms,lat,lon,speed_kmh,bearing`.
 * Puro (sem Android): gravação, leitura e posição em um instante, testado em `TripLogTest`.
 */
object TripLog {
    const val HEADER = "t_ms,lat,lon,speed_kmh,bearing"

    fun line(p: TripPoint): String = listOf(
        p.t.toString(),
        "%.7f".format(Locale.US, p.lat),
        "%.7f".format(Locale.US, p.lon),
        p.speedKmh?.let { "%.1f".format(Locale.US, it) } ?: "",
        p.bearing?.let { "%.1f".format(Locale.US, it) } ?: "",
    ).joinToString(",")

    /** Lê um arquivo gravado; linhas com defeito (e o cabeçalho) são puladas. */
    fun parse(text: String): List<TripPoint> = text.lineSequence().mapNotNull { raw ->
        val f = raw.trim().split(',')
        if (f.size < 5) return@mapNotNull null
        val t = f[0].toLongOrNull() ?: return@mapNotNull null
        val lat = f[1].toDoubleOrNull() ?: return@mapNotNull null
        val lon = f[2].toDoubleOrNull() ?: return@mapNotNull null
        TripPoint(t, lat, lon, f[3].toFloatOrNull(), f[4].toFloatOrNull())
    }.toList()

    /** Nome de arquivo com data e hora, para a lista de viagens (ordena por nome = por data). */
    fun fileName(nowMs: Long): String =
        "viagem_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(nowMs)) + ".csv"

    /**
     * Viagens gravadas na pasta, da mais nova para a mais antiga. Arquivo vazio (o app fechou antes do
     * primeiro ponto) fica de fora.
     */
    fun list(dir: File): List<File> = dir.listFiles { f -> f.name.startsWith("viagem_") && f.name.endsWith(".csv") && f.length() > 0 }
        ?.sortedByDescending { it.name }.orEmpty()

    /** Resumo de uma viagem: distância, tempo andando e parado, média e máxima (km/h). */
    data class Summary(val distanceM: Double, val movingMs: Long, val stoppedMs: Long, val avgKmh: Float, val maxKmh: Float)

    /** Abaixo disso o carro conta como parado (semáforo, trânsito). */
    const val STOPPED_KMH = 3f

    /** Buraco na gravação: mais que isto sem nenhum ponto (app fechado, túnel, GPS sem sinal). */
    private const val HOLE_MS = 30_000L

    fun summary(pts: List<TripPoint>): Summary {
        var dist = 0.0; var moving = 0L; var stopped = 0L; var total = 0L; var max = 0f
        for (i in 1 until pts.size) {
            val a = pts[i - 1]; val b = pts[i]
            val dt = (b.t - a.t).coerceAtLeast(0L)
            val d = RouteSim.distance(a.lat, a.lon, b.lat, b.lon)
            if (dt > HOLE_MS) {
                // andou no buraco (túnel): conta. Não saiu do lugar: o app estava fechado, não é "parado"
                if (d / (dt / 1000.0) * 3.6 > STOPPED_KMH) { dist += d; moving += dt; total += dt }
                continue
            }
            total += dt
            val v = b.speedKmh
            // parado nos dois pontos: o deslocamento é ruído do GPS, não soma distância
            val still = v != null && v < STOPPED_KMH && (a.speedKmh ?: 0f) < STOPPED_KMH
            if (!still) dist += d
            if (v != null) {
                if (v > max) max = v
                if (v < STOPPED_KMH) stopped += dt else moving += dt
            }
        }
        val avg = if (total > 0) (dist / (total / 1000.0) * 3.6).toFloat() else 0f
        return Summary(dist, moving, stopped, avg, max)
    }

    /**
     * A viagem para reproduzir: começa no primeiro ponto (o GPS pode demorar a achar a posição) e os
     * buracos na gravação passam em 2 s, senão o carro ficaria minutos parado na tela.
     */
    fun squeeze(pts: List<TripPoint>): List<TripPoint> {
        var cut = pts.firstOrNull()?.t ?: 0L
        return pts.mapIndexed { i, p ->
            val gap = if (i > 0) p.t - pts[i - 1].t else 0L
            if (gap > HOLE_MS) cut += gap - 2_000L
            p.copy(t = p.t - cut)
        }
    }

    /** Uma linha para a lista de viagens: "12,4 km • média 45 km/h • parado 3 min". */
    fun summaryText(s: Summary): String {
        val pt = Locale("pt", "BR")
        val stoppedMin = s.stoppedMs / 60_000.0
        return "%.1f km • média %.0f km/h • parado %.0f min".format(pt, s.distanceM / 1000.0, s.avgKmh, stoppedMin)
    }

    /** Posição da viagem em [t] ms desde o início (interpolada entre dois pontos); null depois do fim. */
    class Track(private val pts: List<TripPoint>) {
        val durationMs: Long get() = pts.lastOrNull()?.t ?: 0L

        fun at(t: Long): TripPoint? {
            if (pts.isEmpty()) return null
            if (t >= durationMs) return null
            if (t <= pts[0].t) return pts[0]
            var i = 0
            while (i < pts.size - 2 && pts[i + 1].t < t) i++
            val a = pts[i]; val b = pts[i + 1]
            // longe demais para um passo só (buraco na gravação): não desliza pelo mapa, espera e pula
            if (RouteSim.distance(a.lat, a.lon, b.lat, b.lon) > JUMP_M) return a.copy(t = t)
            val span = (b.t - a.t).coerceAtLeast(1L)
            val k = ((t - a.t).toDouble() / span).coerceIn(0.0, 1.0)
            val lat = a.lat + (b.lat - a.lat) * k
            val lon = a.lon + (b.lon - a.lon) * k
            val speed = if (a.speedKmh != null && b.speedKmh != null) a.speedKmh + (b.speedKmh - a.speedKmh) * k.toFloat() else a.speedKmh
            return TripPoint(t, lat, lon, speed, a.bearing ?: b.bearing)
        }

        companion object {
            private const val JUMP_M = 200.0
        }
    }
}

/**
 * Grava pontos numa viagem nova, cerca de um por segundo. Quem chama decide quando parar.
 * O GPS de 1 Hz adianta e atrasa alguns ms: com [minGapMs] de 1 s cravado, metade dos pontos se perderia.
 */
class TripRecorder(val file: File, private val startMs: Long, private val minGapMs: Long = 800L) {
    private var out: BufferedWriter? = file.bufferedWriter().also { it.write(TripLog.HEADER); it.newLine() }
    private var last = Long.MIN_VALUE
    /** Quantos pontos já foram gravados. */
    var points = 0
        private set

    /** Grava se já passou [minGapMs] desde o último ponto. [nowMs] é o relógio do aparelho. */
    fun add(nowMs: Long, lat: Double, lon: Double, speedKmh: Float?, bearing: Float?) {
        val w = out ?: return
        if (last != Long.MIN_VALUE && nowMs - last < minGapMs) return
        last = nowMs
        points++
        w.write(TripLog.line(TripPoint(nowMs - startMs, lat, lon, speedKmh, bearing)))
        w.newLine()
        w.flush() // a cada ponto: se o app fechar, a viagem fica até o último segundo
    }

    fun stop() {
        runCatching { out?.close() }
        out = null
    }
}

/**
 * Grava a viagem enquanto a Estrada está aberta. O arquivo nasce com o primeiro ponto (viagem sem
 * posição não deixa arquivo) e [SPLIT_MS] sem nenhum ponto começa outra viagem. Puro, testado em `TripLogTest`.
 */
class TripKeeper(private val dir: File) {
    private var rec: TripRecorder? = null
    private var lastMs = 0L
    /** Arquivo da viagem sendo gravada agora, ou null. */
    val current: File? get() = rec?.file

    /** [nowMs] é o relógio que não pula (o do aparelho pode ser acertado no meio); [wallMs] dá o nome. */
    fun add(nowMs: Long, wallMs: Long, lat: Double, lon: Double, speedKmh: Float?, bearing: Float?) {
        // armazenamento cheio ou removido no meio do caminho não pode derrubar o app
        runCatching {
            if (rec != null && nowMs - lastMs > SPLIT_MS) stop()
            val r = rec ?: TripRecorder(freeName(wallMs), nowMs).also { rec = it }
            lastMs = nowMs
            r.add(nowMs, lat, lon, speedKmh, bearing)
        }.onFailure { stop() }
    }

    fun stop() {
        rec?.stop()
        rec = null
    }

    /** Nome pela data e hora; nunca um que já existe (o relógio pode ter voltado). */
    private fun freeName(wallMs: Long): File {
        dir.mkdirs()
        return generateSequence(wallMs) { it + 1000 }.map { File(dir, TripLog.fileName(it)) }.first { !it.exists() }
    }

    companion object {
        const val SPLIT_MS = 10 * 60_000L
    }
}

/** Relógio da reprodução de uma viagem: [pause] quando o app sai da frente, [resume] na volta. */
class TripPlayer(points: List<TripPoint>) {
    private val track = TripLog.Track(TripLog.squeeze(points))
    private var played = 0L
    private var since: Long? = null
    val durationMs: Long get() = track.durationMs

    fun resume(nowMs: Long) { if (since == null) since = nowMs }

    fun pause(nowMs: Long) {
        played = positionMs(nowMs)
        since = null
    }

    fun positionMs(nowMs: Long): Long = played + (since?.let { nowMs - it } ?: 0L)

    /** Onde o carro estava neste instante da reprodução; null = a viagem acabou. */
    fun at(nowMs: Long): TripPoint? = track.at(positionMs(nowMs))
}
