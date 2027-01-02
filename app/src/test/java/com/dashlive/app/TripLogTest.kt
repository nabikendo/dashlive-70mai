package com.dashlive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale
import java.util.TimeZone
import javax.xml.parsers.DocumentBuilderFactory

class TripLogTest {

    private val text = """
        t_ms,lat,lon,speed_kmh,bearing
        0,-10.0000000,-48.0000000,40.0,90.0
        lixo sem vírgulas
        1000,-10.0010000,-48.0000000,60.0,
        2000,-10.0020000,-48.0000000,,0.0
    """.trimIndent()

    @Test fun parseSkipsHeaderAndBadLines() {
        val pts = TripLog.parse(text)
        assertEquals(3, pts.size)
        assertEquals(1000L, pts[1].t)
        assertNull(pts[1].bearing)
        assertNull(pts[2].speedKmh)
    }

    @Test fun lineRoundTrip() {
        val p = TripPoint(1500L, -10.5, -48.25, 72.3f, 181.0f)
        val back = TripLog.parse(TripLog.line(p)).single()
        assertEquals(p.t, back.t)
        assertEquals(p.lat, back.lat, 1e-6)
        assertEquals(p.lon, back.lon, 1e-6)
        assertEquals(72.3f, back.speedKmh!!, 0.05f)
        assertEquals(181.0f, back.bearing!!, 0.05f)
    }

    @Test fun trackInterpolatesAndEnds() {
        val tr = TripLog.Track(TripLog.parse(text))
        assertEquals(2000L, tr.durationMs)
        val mid = tr.at(500L)!!
        assertEquals(-10.0005, mid.lat, 1e-7)
        assertEquals(50f, mid.speedKmh!!, 1e-3f)
        assertEquals(90f, mid.bearing!!, 1e-3f)
        assertNull(tr.at(2000L))
        assertEquals(-10.0, tr.at(-5L)!!.lat, 1e-9)
    }

    @Test fun recorderKeepsOnePointPerGap() {
        val f = File.createTempFile("viagem_teste", ".csv")
        val r = TripRecorder(f, startMs = 1_000L)
        r.add(1_000L, -10.0, -48.0, 10f, 0f)
        r.add(1_400L, -10.1, -48.0, 11f, 0f)   // dentro de 1 s: descartado
        r.add(2_100L, -10.2, -48.0, 12f, 0f)
        r.stop()
        val pts = TripLog.parse(f.readText())
        assertEquals(2, pts.size)
        assertEquals(0L, pts[0].t)
        assertEquals(1100L, pts[1].t)
        assertTrue(TripLog.fileName(0L).startsWith("viagem_") && TripLog.fileName(0L).endsWith(".csv"))
        f.delete()
    }

    @Test fun gpsDeUmPorSegundoNaoPerdePontos() {
        val f = File.createTempFile("viagem_teste", ".csv")
        val r = TripRecorder(f, startMs = 0L)
        var t = 0L
        for (i in 0 until 60) { r.add(t, -10.0, -48.0, 10f, 0f); t += if (i % 2 == 0) 985L else 1015L }
        for (i in 0 until 20) { r.add(t, -10.0, -48.0, 10f, 0f); t += 500L } // GPS de 2 por segundo: um sim, um não
        r.stop()
        assertEquals(60 + 10, TripLog.parse(f.readText()).size)
        f.delete()
    }

    @Test fun summaryTextIsReadable() {
        val s = TripLog.Summary(distanceM = 12_400.0, movingMs = 600_000L, stoppedMs = 180_000L, avgKmh = 45.2f, maxKmh = 80f, totalMs = 1_000_000)
        assertEquals("12,4 km • média 45 km/h • parado 3 min", TripLog.summaryText(s))
    }

    @Test fun listSkipsEmptyFiles() {
        val dir = kotlin.io.path.createTempDirectory("viagens").toFile()
        File(dir, "viagem_20261127_190512.csv").writeText("")
        File(dir, "viagem_20261127_235900.csv").writeText(TripLog.HEADER + "\n0,-23.5,-46.6,0.0,\n")
        File(dir, "outra_coisa.csv").writeText("x")
        val names = TripLog.list(dir).map { it.name }
        assertEquals(listOf("viagem_20261127_235900.csv"), names)
        dir.deleteRecursively()
    }

    /** Ponto a [y] metros para o norte (111.195 m por grau, como em RouteSim.distance). */
    private fun p(sec: Int, y: Double, kmh: Float? = null) = TripPoint(sec * 1000L, -30.0 + y / 111_195.0, -20.0, kmh, 0f)

    /** O app ficou fechado 40 min no mesmo lugar: não é "parado", nem estraga a média. */
    @Test fun appFechadoNaoContaNoResumo() {
        val pts = (0..60).map { p(it, it * 10.0, 36f) } + (0..60).map { p(2460 + it, 600 + it * 10.0, 36f) }
        val s = TripLog.summary(pts)
        assertEquals(1200.0, s.distanceM, 3.0)
        assertEquals(0L, s.stoppedMs)
        assertEquals(36f, s.avgKmh, 0.5f)
    }

    /** Túnel de 1 min a 60 km/h: a distância e o tempo contam. */
    @Test fun tunelContaNoResumo() {
        val pts = listOf(p(0, 0.0, 60f), p(1, 16.7, 60f), p(61, 1016.7, 60f), p(62, 1033.4, 60f))
        val s = TripLog.summary(pts)
        assertEquals(1033.4, s.distanceM, 2.0)
        assertEquals(62_000L, s.movingMs)
        assertEquals(60f, s.avgKmh, 0.5f)
    }

    @Test fun aReproducaoPulaOsBuracos() {
        val pl = TripPlayer(listOf(p(45, 0.0, 36f), p(46, 10.0, 36f), p(2446, 5000.0, 50f), p(2447, 5014.0, 50f)))
        assertEquals(4_000L, pl.durationMs) // 1 s + buraco em 2 s + 1 s
        pl.resume(0L)
        assertEquals(-30.0, pl.at(0L)!!.lat, 1e-9) // não espera os 45 s do GPS achar a posição
        assertEquals("deslizou pelo buraco", p(0, 10.0).lat, pl.at(2_000L)!!.lat, 1e-9)
        assertEquals(p(0, 5007.0).lat, pl.at(3_500L)!!.lat, 1e-6)
        assertNull(pl.at(4_000L))
    }

    @Test fun aReproducaoEsperaQuandoOAppSai() {
        val pl = TripPlayer((0..100).map { p(it, it * 10.0, 36f) })
        pl.resume(1_000L)
        assertEquals(10_000L, pl.at(11_000L)!!.t)
        pl.pause(11_000L)
        pl.pause(500_000L) // parar de novo não conta tempo
        assertEquals(10_000L, pl.at(900_000L)!!.t)
        pl.resume(1_000_000L)
        pl.resume(1_005_000L) // continuar de novo também não
        assertEquals(20_000L, pl.at(1_010_000L)!!.t)
    }

    private fun tempDir() = kotlin.io.path.createTempDirectory("viagens").toFile()

    @Test fun viagemSemPosicaoNaoDeixaArquivo() {
        val dir = tempDir()
        TripKeeper(dir).stop()
        assertEquals(0, dir.list()!!.size)
        dir.deleteRecursively()
    }

    @Test fun dezMinutosSemPontoComecamOutraViagem() {
        val dir = tempDir()
        val k = TripKeeper(dir)
        val wall = 1_795_000_000_000L
        for (i in 0..5) k.add(i * 1000L, wall + i * 1000L, -30.0, -20.0, 10f, 0f)
        for (i in 300..305) k.add(i * 1000L, wall + i * 1000L, -30.0, -20.0, 10f, 0f) // 5 min: a mesma
        for (i in 1000..1003) k.add(i * 1000L, wall + i * 1000L, -30.0, -20.0, 10f, 0f) // 11 min: outra
        k.stop()
        val files = TripLog.list(dir)
        assertEquals(listOf(4, 12), files.map { TripLog.parse(it.readText()).size })
        assertEquals("a outra viagem começa do zero", 0L, TripLog.parse(files[0].readText())[0].t)
        dir.deleteRecursively()
    }

    /** O relógio do aparelho foi acertado para trás: nunca grava por cima de outra viagem. */
    @Test fun nuncaGravaPorCimaDeOutra() {
        val dir = tempDir()
        val wall = 1_795_000_000_000L
        repeat(2) { TripKeeper(dir).apply { add(0L, wall, -30.0, -20.0, 10f, 0f); stop() } }
        assertEquals(2, TripLog.list(dir).size)
        dir.deleteRecursively()
    }

    @Test fun semOndeGravarNaoDerrubaOApp() {
        val f = File.createTempFile("nao_e_pasta", "")
        val k = TripKeeper(File(f, "viagens"))
        k.add(0L, 0L, -30.0, -20.0, 10f, 0f)
        assertNull(k.current)
        f.delete()
    }

    // ---------------------------------------------------------------- na tela e em GPX

    /** Um grau de latitude na conta de distância do app (Terra redonda, raio de 6.371 km). */
    private val DEGREE_M = Math.toRadians(1.0) * 6_371_000

    @Test fun nomeDaViagemNaTela() {
        assertEquals("02/01/2027 08:15", TripLog.label(File("viagem_20270102_081530.csv")))
        assertEquals("viagem_de_teste", TripLog.label(File("viagem_de_teste.csv")))
    }

    /** 10 min andando a 60 km/h, 5 parado no semáforo, 10 a 90 (e mais 30 s, para a conta não cair no arredondamento). */
    private val busy = buildList {
        var t = 0L; var y = 0.0
        fun go(seconds: Int, kmh: Float) = repeat(seconds) { t += 1000; y += kmh / 3.6; add(TripPoint(t, -30.0 + y / DEGREE_M, -20.0, kmh, 0f)) }
        go(600, 60f); go(300, 0f); go(630, 90f)
    }

    @Test fun numerosDaViagem() {
        assertEquals(
            listOf("25,7 km em 25 min", "Parado: 5 min", "Velocidade média: 61 km/h (75 sem as paradas)", "Velocidade máxima: 90 km/h"),
            TripLog.details(TripLog.summary(busy)),
        )
        // sem parada não há o que separar; passando de uma hora, em horas
        val long = (0..4000).map { TripPoint(it * 1000L, -30.0 + it * 20 / DEGREE_M, -20.0, 72f, 0f) }
        assertEquals(listOf("80,0 km em 1 h 07 min", "Velocidade média: 72 km/h", "Velocidade máxima: 72 km/h"), TripLog.details(TripLog.summary(long)))
    }

    @Test fun gpxTemHoraCertaVelocidadeETrechos() {
        val zone = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/Sao_Paulo")) // 3 h atrás do UTC
            val pts = listOf(
                TripPoint(0, -23.5614, -46.6559, null, null), TripPoint(1000, -23.5615, -46.6560, 36f, 90f),
                TripPoint(61_000, -23.5650, -46.6600, 54f, 90f), TripPoint(62_000, -23.5651, -46.6601, 54f, 90f),
            )
            val xml = StringBuilder().also { TripLog.writeGpx(pts, File("viagem_20270102_223000.csv"), it) }.toString()
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())
            fun all(tag: String) = doc.getElementsByTagName(tag).let { l -> (0 until l.length).map { l.item(it) } }
            assertEquals("DashLive 02/01/2027 22:30", all("name").single().textContent)
            assertEquals(listOf(2, 2), all("trkseg").map { seg -> (0 until seg.childNodes.length).count { seg.childNodes.item(it).nodeName == "trkpt" } })
            assertEquals(listOf("2027-01-03T01:30:00Z", "2027-01-03T01:30:01Z", "2027-01-03T01:31:01Z", "2027-01-03T01:31:02Z"), all("time").map { it.textContent })
            assertEquals("-23.561400", all("trkpt")[0].attributes.getNamedItem("lat").nodeValue)
            assertEquals(listOf("10.0", "15.0", "15.0"), all("tp:speed").map { it.textContent })
            System.getProperty("dashlive.telas")?.let { File(it).mkdirs(); File(it, "viagem.gpx").writeText(xml) }
        } finally {
            TimeZone.setDefault(zone)
        }
    }

    /** O Android do aparelho pode usar outros algarismos ou vírgula: o arquivo tem de sair igual. */
    @Test fun gpxNaoDependeDoIdiomaDoAparelho() {
        val now = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG"))
            val xml = StringBuilder().also { TripLog.writeGpx(busy.take(2), File("viagem_20270102_081530.csv"), it) }.toString()
            assertTrue(xml, xml.all { it.code < 128 })
        } finally {
            Locale.setDefault(now)
        }
    }
}
