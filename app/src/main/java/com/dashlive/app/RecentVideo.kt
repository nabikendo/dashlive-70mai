package com.dashlive.app

/**
 * Os últimos segundos do vídeo, do jeito que chegaram da câmera (H.264), para salvar sem recodificar. O trecho começa
 * sempre num quadro-chave. Se a conexão cair, o que já chegou continua valendo. Puro, testado em `RecentVideoTest`.
 */
class RecentVideo(private val keepMs: Long = KEEP_MS, private val maxBytes: Long = MAX_BYTES) {
    /** Um quadro em Annex B. [timeUs] = instante dele no vídeo; [atMs] = quando chegou. */
    class Frame(val bytes: ByteArray, val key: Boolean, val timeUs: Long, val atMs: Long)

    /** Trecho pronto para gravar; o primeiro quadro está no instante 0. */
    class Clip(val sps: ByteArray, val pps: ByteArray, val frames: List<Frame>) {
        val seconds get() = ((frames.last().timeUs + 500_000) / 1_000_000).toInt()
    }

    /** Cada grupo começa num quadro-chave e vai até o próximo. */
    private val groups = ArrayDeque<ArrayList<Frame>>()
    private var sps = ByteArray(0)
    private var pps = ByteArray(0)
    private var size = 0L
    private var lastRtp = 0L

    /** Chegou um quadro. [rtp] = relógio da câmera, em 1/90.000 s e 32 bits. */
    @Synchronized
    fun add(bytes: ByteArray, key: Boolean, rtp: Long, sps: ByteArray, pps: ByteArray, nowMs: Long) {
        // outro formato de vídeo não cabe no mesmo arquivo
        if (!sps.contentEquals(this.sps) || !pps.contentEquals(this.pps)) { clear(); this.sps = sps; this.pps = pps }
        val last = groups.lastOrNull()?.last()
        if (key) groups.addLast(ArrayList()) else if (last == null) return
        val step = (rtp - lastRtp) and 0xFFFFFFFFL
        lastRtp = rtp
        val time = when {
            last == null -> 0L
            step in 1..RTP_HZ -> last.timeUs + step * 1_000_000 / RTP_HZ
            else -> last.timeUs + (nowMs - last.atMs).coerceAtLeast(1) * 1000 // conexão nova: vale o relógio do aparelho
        }
        groups.last() += Frame(bytes, key, time, nowMs)
        size += bytes.size
        while (groups.size > 1 && (groups[1][0].atMs <= nowMs - keepMs || size > maxBytes)) {
            size -= groups.removeFirst().sumOf { it.bytes.size }
        }
        if (size > maxBytes) clear()
    }

    @Synchronized
    fun clear() { groups.clear(); size = 0 }

    /** Pelo menos os últimos [ms] (ou o que houver); null = não chegou vídeo nesse tempo. */
    @Synchronized
    fun last(ms: Long, nowMs: Long): Clip? {
        val from = groups.indexOfLast { it[0].atMs <= nowMs - ms }.coerceAtLeast(0)
        val frames = groups.drop(from).flatten()
        if (frames.size < 2 || frames.last().atMs <= nowMs - ms) return null
        val start = frames[0].timeUs
        // relógio da câmera fora do padrão: mantém o ritmo, com a duração de verdade
        val real = (frames.last().atMs - frames[0].atMs) * 1000.0
        val k = (real / (frames.last().timeUs - start)).takeIf { real > 5_000_000 && it !in 0.9..1.1 } ?: 1.0
        return Clip(sps, pps, frames.map { Frame(it.bytes, it.key, ((it.timeUs - start) * k).toLong(), it.atMs) })
    }

    companion object {
        private const val KEEP_MS = 30_000L
        /** 30 s de 640×360 dão uns 8 MB; isto só protege a memória de uma câmera pesada. */
        private const val MAX_BYTES = 48_000_000L
        private const val RTP_HZ = 90_000L
    }
}
