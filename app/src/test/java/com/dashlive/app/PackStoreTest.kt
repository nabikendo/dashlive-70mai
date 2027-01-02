package com.dashlive.app

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import kotlin.io.path.createTempDirectory

/** Mapas offline em disco: baixar, parar, continuar e atualizar sem ficar sem mapa. */
class PackStoreTest {
    private val dir = createTempDirectory("mapas").toFile()
    private var now = 1_800_000_000_000L
    private val store = PackStore(dir) { now }
    @After fun clean() { dir.deleteRecursively() }

    /** Área de 0,09° × 0,09°: 4 pedaços. */
    private val region = OsmPacks.Region("R1", "Cidade", -30.0, -20.0, -30.045, -20.045, -29.955, -19.955)
    private fun plan() = PackStore.plan(region, now)

    /** Servidor de mentira: cada pedaço tem uma rua com o nome da [edition]; do pedido [dies] em diante, não responde. */
    private inner class Server(val edition: String, val dies: Int = Int.MAX_VALUE, val error: () -> Throwable = { IOException("502") }) : (DoubleArray) -> String {
        val asked = ArrayList<DoubleArray>()
        override fun invoke(c: DoubleArray): String {
            if (asked.size >= dies) throw error()
            asked += c
            val (s, w) = c
            val id = Math.round(s * 1e4) * 1_000_000 + Math.round(w * 1e4)
            return """{"elements":[{"type":"way","id":$id,"nodes":[1,2],"tags":{"highway":"residential","name":"$edition"},
                "geometry":[{"lat":${s + 0.01},"lon":${w + 0.01}},{"lat":${s + 0.02},"lon":${w + 0.01}}]}]}"""
        }
    }

    private fun get(server: Server, plan: OsmPack.Info = plan(), stopAfter: Int = Int.MAX_VALUE) =
        store.download(plan, server, cancel = { server.asked.size >= stopAfter }, progress = { _, _, _ -> })

    private fun failing(block: () -> Unit): String {
        try { block() } catch (e: IOException) { return e.message!! }
        fail("devia ter falhado"); return ""
    }

    /** De que edição são as ruas do mapa em uso. */
    private fun streets(): List<String> {
        val map = store.read(store.list().single())!!.extract(-30.0, -20.0, 12_000)
        return map.ways.map { it.tags["name"]!! }
    }

    @Test fun baixaACidadeInteira() {
        val steps = ArrayList<String>()
        val info = store.download(plan(), Server("2026"), { false }) { done, total, text -> steps += "$done/$total $text" }
        assertTrue(info.complete)
        assertEquals(4, info.ways)
        assertEquals(List(4) { "2026" }, streets())
        assertEquals("0/4 Baixando Cidade: pedaço 1 de 4…", steps.first())
        assertEquals("4/4 Juntando o mapa…", steps.last())
        assertNull("sobrou download por terminar", store.half("R1"))
        assertEquals("sobraram arquivos", listOf("R1.json", "R1.meta.json"), dir.list()!!.sorted())
    }

    @Test fun naPrimeiraVezOQueChegouJaServeEContinuaDeOndeParou() {
        val text = failing { get(Server("2026", dies = 3)) }
        assertEquals("Servidor de mapa fora do ar: 3 de 4 pedaços salvos. Toque em Continuar mais tarde.", text)
        assertFalse(store.list().single().complete)
        assertEquals(3, streets().size)
        val rest = Server("2026")
        val info = get(rest, store.half("R1")!!)
        assertEquals("baixou de novo o que já tinha", 1, rest.asked.size)
        assertTrue(info.complete)
        assertEquals(4, streets().size)
    }

    @Test fun atualizacaoQueFalhaNaoTiraOMapaAntigo() {
        get(Server("2026"))
        now += 90 * 86_400_000L
        val text = failing { get(Server("2027", dies = 3)) }
        assertTrue(text, "3 de 4" in text && "continua valendo" in text)
        val info = store.list().single()
        assertTrue("o mapa em uso ficou pela metade", info.complete)
        assertEquals(List(4) { "2026" }, streets())
        assertEquals(3, store.half("R1")!!.chunksDone)
        // continuar só busca o que falta, e aí sim troca
        val rest = Server("2027")
        get(rest, store.half("R1")!!)
        assertEquals(1, rest.asked.size)
        assertEquals(List(4) { "2027" }, streets())
        assertNull(store.half("R1"))
    }

    @Test fun pararAAtualizacaoTambemNao() {
        get(Server("2026"))
        val info = get(Server("2027"), stopAfter = 2)
        assertTrue(info.complete)
        assertEquals(List(4) { "2026" }, streets())
        assertEquals(2, store.half("R1")!!.chunksDone)
    }

    @Test fun servidorForaDesdeOComecoNaoDeixaRastro() {
        get(Server("2026"))
        assertEquals("502", failing { get(Server("2027", dies = 0)) })
        assertEquals(List(4) { "2026" }, streets())
        assertNull("nada chegou: não há o que continuar", store.half("R1"))
        // e sem mapa nenhum, não inventa um vazio
        store.delete("R1")
        assertEquals("502", failing { get(Server("2027", dies = 0)) })
        assertEquals(0, dir.list()!!.size)
    }

    /** O Android encerra o app no meio do pedido: nada depois dele roda. */
    @Test fun appFechadoNoMeioDaAtualizacao() {
        get(Server("2026"))
        try { get(Server("2027", dies = 2) { ThreadDeath() }); fail() } catch (_: ThreadDeath) {}
        val again = PackStore(dir) { now } // o app abre de novo
        assertTrue(again.list().single().complete)
        assertEquals(List(4) { "2026" }, streets())
        assertEquals(2, again.half("R1")!!.chunksDone)
    }

    /** Faltou memória para juntar: o que estava em uso continua, e os pedaços também. */
    @Test fun falhaAoJuntarNaoEstragaOMapa() {
        get(Server("2026"))
        val bad = { _: DoubleArray -> "não é um mapa" }
        runCatching { store.download(plan(), bad, { false }) { _, _, _ -> } }.onSuccess { fail() }
        assertEquals(List(4) { "2026" }, streets())
    }

    @Test fun outraAreaOuPedacosVelhosRecomecam() {
        failing { get(Server("2026", dies = 3)) }
        val bigger = PackStore.plan(OsmPacks.Region("R1", "Cidade", -30.0, -20.0, -30.045, -20.045, -29.955, -19.9), now)
        val s = Server("2026")
        get(s, bigger)
        assertEquals(bigger.chunks, s.asked.size)
        // parado há meses: misturar com os de agora deixaria ruas que não se encontram
        failing { get(Server("2026", dies = 2)) }
        now += 60 * 86_400_000L
        val later = Server("2027")
        get(later)
        assertEquals(4, later.asked.size)
        assertEquals(List(4) { "2027" }, streets())
    }

    /** O download que a versão 1.12 deixou no meio: não guardava a área junto dos pedaços. */
    @Test fun continuaODownloadDaVersaoAnterior() {
        failing { get(Server("2026", dies = 3)) }
        assertTrue(File(dir, "R1.parts/area.txt").delete())
        val half = store.half("R1")
        assertNotNull(half)
        assertEquals(3, half!!.chunksDone)
        val rest = Server("2026")
        get(rest, half)
        assertEquals(1, rest.asked.size)
        assertEquals(4, streets().size)
    }

    @Test fun apagarLevaTudo() {
        get(Server("2026"))
        get(Server("2027"), stopAfter = 2)
        store.delete("R1")
        assertEquals(0, dir.list()!!.size)
        assertEquals(0, store.list().size)
    }
}
