package com.dashlive.app

import java.io.File
import java.io.IOException
import kotlin.math.abs

/**
 * Os mapas offline em disco. Cada região tem `<id>.json` (as ruas) e `<id>.meta.json` (nome, área, data). Kotlin
 * puro, testado em `PackStoreTest`.
 *
 * O download vai para `<id>.parts`, um arquivo por pedaço, e pode parar e continuar. Na primeira vez, o que já chegou
 * é usado. Numa atualização, o mapa completo que existe só sai quando o novo chegou inteiro: internet que cai,
 * servidor fora do ar ou app fechado no meio não deixam a pessoa sem mapa.
 */
internal class PackStore(private val dir: File, private val clock: () -> Long = System::currentTimeMillis) {
    private fun map(id: String) = File(dir, "$id.json")
    private fun meta(id: String) = File(dir, "$id.meta.json")
    private fun parts(id: String) = File(dir, "$id.parts")
    private fun part(id: String, i: Int) = File(parts(id), "$i.json")
    /** A área do download em andamento: numa atualização pode não ser a do mapa em uso. */
    private fun area(id: String) = File(parts(id), "area.txt")

    private fun info(f: File): OsmPack.Info? = runCatching { OsmPack.Info.fromJson(f.readText()) }.getOrNull()

    fun list(): List<OsmPack.Info> =
        dir.listFiles { f -> f.name.endsWith(".meta.json") }.orEmpty().mapNotNull(::info).sortedBy { it.name }

    fun read(p: OsmPack.Info): OsmPack? = map(p.id).takeIf { it.exists() }?.let { OsmPack.parse(it.readText(), p) }

    fun delete(id: String) {
        map(id).delete(); meta(id).delete()
        parts(id).deleteRecursively()
    }

    /** O download desta região que parou no meio, com quantos pedaços já chegaram; null = nada a continuar. */
    fun half(id: String): OsmPack.Info? {
        // versões antigas não guardavam a área: o mapa incompleto é o próprio download
        val plan = info(area(id)) ?: info(meta(id))?.takeIf { !it.complete } ?: return null
        return plan.copy(chunksDone = (0 until plan.chunks).count { part(id, it).exists() })
    }

    /**
     * Baixa [plan], ou continua se o download da mesma área parou no meio. [fetch] busca um pedaço (s, w, n, e);
     * [progress] recebe (pedaços prontos, total, texto); [cancel] para no fim do pedaço atual. Devolve o mapa que ficou
     * em uso. Se o servidor falhar, lança uma [IOException] que diz o que ficou guardado.
     */
    fun download(
        plan: OsmPack.Info, fetch: (DoubleArray) -> String, cancel: () -> Boolean, progress: (Int, Int, String) -> Unit,
    ): OsmPack.Info {
        val id = plan.id
        val chunks = OsmPack.chunks(plan.s, plan.w, plan.n, plan.e, OsmPacks.STEP)
        // pedaços de outra área (os limites da cidade mudaram) ou de muito tempo atrás não se misturam com os de agora
        half(id).let { if (it == null || !sameArea(it, plan) || plan.savedAt - it.savedAt > STALE_MS) parts(id).deleteRecursively() }
        parts(id).mkdirs()
        replace(area(id), plan.toJson())

        var done = chunks.indices.count { part(id, it).exists() }
        var failed: Exception? = null
        for ((i, c) in chunks.withIndex()) {
            if (part(id, i).exists()) continue
            if (cancel()) break
            progress(done, chunks.size, "Baixando ${plan.name}: pedaço ${done + 1} de ${chunks.size}…")
            try {
                replace(part(id, i), fetch(c))
                done++
            } catch (e: Exception) {
                failed = e
                break // servidor fora: guarda o que tem e deixa continuar depois
            }
        }
        val complete = done == chunks.size
        val old = info(meta(id))?.takeIf { it.complete && map(id).exists() }
        if (done == 0) {
            parts(id).deleteRecursively()
            if (old == null || failed != null) throw IOException(failed?.message ?: "nada baixado", failed)
        }
        if (!complete && old != null) {
            if (failed != null) throw IOException("Servidor de mapa fora do ar: $done de ${chunks.size} pedaços da atualização salvos. O mapa que você tem continua valendo; toque nele mais tarde para continuar.", failed)
            return old
        }
        progress(done, chunks.size, "Juntando o mapa…")
        val (merged, ways) = OsmPack.merge(chunks.indices.map { part(id, it) }.filter { it.exists() }.map { it.readText() })
        replace(map(id), merged)
        val now = plan.copy(ways = ways, bytes = map(id).length(), savedAt = clock(), chunks = chunks.size, chunksDone = done)
        replace(meta(id), now.toJson())
        if (complete) parts(id).deleteRecursively()
        if (failed != null) throw IOException("Servidor de mapa fora do ar: $done de ${chunks.size} pedaços salvos. Toque em Continuar mais tarde.", failed)
        return now
    }

    /** Troca o arquivo de uma vez: quem lê, ou o app fechado no meio, nunca encontra metade. */
    private fun replace(f: File, text: String) {
        val tmp = File(f.path + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { tmp.delete(); throw IOException("não deu para gravar o mapa") }
    }

    private fun sameArea(a: OsmPack.Info, b: OsmPack.Info) =
        a.chunks == b.chunks && listOf(a.s - b.s, a.w - b.w, a.n - b.n, a.e - b.e).all { abs(it) < 1e-6 }

    companion object {
        private const val STALE_MS = 30 * 86_400_000L

        /** O que baixar de uma região: a área, limitada em volta do centro. */
        fun plan(r: OsmPacks.Region, nowMs: Long = System.currentTimeMillis()): OsmPack.Info {
            val (s, w, n, e) = OsmPack.clip(r.s, r.w, r.n, r.e, r.lat, r.lon, OsmPacks.RADIUS_M)
            return OsmPack.Info(r.id, r.name, s, w, n, e, 0, 0, nowMs, OsmPack.chunks(s, w, n, e, OsmPacks.STEP).size, 0)
        }
    }
}
