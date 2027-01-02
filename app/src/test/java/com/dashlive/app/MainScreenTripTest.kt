package com.dashlive.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import java.io.ByteArrayOutputStream
import java.io.File

/** Viagens na tela de verdade: gravar, reproduzir, sair do app no meio e voltar. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = TABLET)
class MainScreenTripTest {
    private val dir get() = File(RuntimeEnvironment.getApplication().getExternalFilesDir(null), "viagens").apply { mkdirs() }
    private fun trips() = TripLog.list(dir)

    /** Viagem gravada de 2 min, a 36 km/h. */
    private fun savedTrip(name: String = "viagem_20261201_080000.csv", seconds: Int = 120) = File(dir, name).apply {
        writeText(TripLog.HEADER + "\n" + (0..seconds).joinToString("\n") {
            TripLog.line(TripPoint(it * 1000L, -30.0 + it * 10 / OsmMap.M_PER_DEG_LAT, -20.0, 36f, 0f))
        })
    }

    @Test fun aReproducaoContinuaDepoisDeSairEVoltar() {
        val f = savedTrip()
        val s = MainScreen()
        s.activity.road.trips.start(f)
        s.advance(20_000)
        assertEquals(36f, s.road.speedKmh!!, 0.1f)
        assertFalse("o GPS não entra na reprodução", s.gpsRequested)
        s.leave(); s.advance(600_000); s.comeBack() // 10 min em outro app
        s.advance(5_000)
        assertTrue("a reprodução parou", s.activity.road.trips.replaying)
        assertEquals("a velocidade não anda", 36f, s.road.speedKmh!!, 0.1f)
        assertFalse("o GPS voltou no meio da reprodução", s.gpsRequested)
        s.advance(90_000) // 115 s de 120
        assertTrue("o tempo fora do app contou", s.activity.road.trips.replaying)
        s.advance(6_000)
        assertFalse("não acabou", s.activity.road.trips.replaying)
        s.close()
    }

    @Test fun oGpsVoltaQuandoAReproducaoPara() {
        val f = savedTrip()
        val s = MainScreen()
        assertTrue(s.gpsRequested)
        s.activity.road.trips.start(f)
        s.advance(5_000)
        s.activity.road.trips.stop()
        assertTrue("a Estrada ficou sem GPS", s.gpsRequested)
        assertNull("velocidade da viagem na tela", s.road.speedKmh)
        s.gps(-30.0, -20.0, 54f, 90f)
        assertEquals(54f, s.road.speedKmh!!, 0.1f)
        assertEquals("a viagem de verdade não foi gravada", 2, trips().size)
        s.close()
    }

    @Test fun naReproducaoOAvisoDeColisaoNaoUsaAVelocidadeDaViagem() {
        val f = savedTrip()
        val s = MainScreen()
        s.activity.road.trips.start(f)
        s.advance(5_000)
        assertNull(s.activity.road.speed())
        s.close()
    }

    @Test fun gravaUmPontoPorSegundoComAEstradaAberta() {
        val s = MainScreen()
        for (i in 0 until 10) { s.gps(-30.0 + i * 10 / OsmMap.M_PER_DEG_LAT, -20.0, 36f, 0f); s.advance(950) }
        s.close()
        assertEquals(10, TripLog.parse(trips().single().readText()).size)
    }

    @Test fun semPosicaoNaoDeixaViagemVazia() {
        val s = MainScreen()
        s.advance(5_000)
        s.close()
        assertEquals(0, dir.list()!!.size)
    }

    /** Fechar a Estrada no meio da reprodução também encerra a reprodução. */
    @Test fun fecharAEstradaParaAReproducao() {
        val f = savedTrip()
        val s = MainScreen()
        s.activity.road.trips.start(f)
        s.advance(2_000)
        s.activity.findViewById<android.view.View>(R.id.btnRoad).performClick()
        s.advance(500)
        assertFalse(s.activity.road.trips.replaying)
        assertFalse("sem Estrada e sem ADAS o GPS fica desligado", s.gpsRequested)
        s.close()
    }

    // ---------------------------------------------------------------- a lista e cada viagem

    private val rows get() = { s: MainScreen -> (s.dialog as AlertDialog).listView.let { l -> (0 until l.count).map { l.getItemAtPosition(it).toString() } } }

    private fun MainScreen.openList() {
        activity.findViewById<android.view.View>(R.id.btnRoad).performLongClick()
        advance(300)
        assertNotNull("a lista não abriu: ${ShadowToast.getTextOfLatestToast()}", dialog)
    }

    private fun MainScreen.openTrip(i: Int = 0) {
        openList()
        val l = (dialog as AlertDialog).listView
        shadowOf(l).performItemClick(i)
        advance(200)
    }

    private fun MainScreen.push(text: String) { item<Button>(text).performClick(); advance(200) }

    @Test fun aListaMostraOsNumerosDeCadaViagemEOTotal() {
        savedTrip()
        savedTrip("viagem_20261202_193000.csv", seconds = 600)
        val s = MainScreen()
        s.openList()
        assertTrue("${rows(s)}", s.until { rows(s).all { "km" in it } })
        assertEquals(listOf("02/12/2026 19:30\n6,0 km • média 36 km/h • parado 0 min", "01/12/2026 08:00\n1,2 km • média 36 km/h • parado 0 min"), rows(s))
        assertTrue(s.until { s.views().filterIsInstance<TextView>().any { it.text == "2 viagens • 7,2 km" } })
        s.saveDialog("tablet_viagens")
        s.close()
    }

    @Test fun umaViagemMostraOsNumerosEReproduz() {
        savedTrip("viagem_20261202_193000.csv", seconds = 600)
        val s = MainScreen()
        s.openTrip()
        s.item<TextView>("6,0 km em 10 min")
        s.item<TextView>("Velocidade máxima: 36 km/h")
        s.saveDialog("tablet_viagem")
        s.push("Reproduzir na Estrada")
        assertTrue(s.activity.road.trips.replaying)
        s.advance(2_000)
        assertEquals(36f, s.road.speedKmh!!, 0.1f)
        // com uma reprodução aberta, a lista vira "parar"
        s.openList()
        s.press(AlertDialog.BUTTON_POSITIVE)
        assertFalse(s.activity.road.trips.replaying)
        s.close()
    }

    @Test fun compartilhaEmGpx() {
        savedTrip()
        val s = MainScreen()
        s.openTrip()
        s.push("Compartilhar")
        lateinit var chooser: Intent
        assertTrue("não abriu o compartilhar", s.until { shadowOf(s.activity).nextStartedActivity?.also { chooser = it } != null })
        val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals("application/gpx+xml", send.type)
        val uri = send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)!!
        assertTrue("$uri", uri.toString().endsWith("/viagens/viagem_20261201_080000.gpx"))
        assertTrue("o outro app não pode ler", send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        val exports = File(s.activity.cacheDir, "viagens")
        assertEquals(121, Regex("<trkpt ").findAll(exports.listFiles()!!.single().readText()).count())
        // apagar a viagem apaga também a cópia que foi compartilhada
        s.openTrip()
        s.push("Apagar esta viagem")
        s.press(AlertDialog.BUTTON_POSITIVE)
        assertEquals(0, trips().size)
        assertFalse(exports.exists())
        s.close()
    }

    @Test fun salvaEmArquivo() {
        savedTrip()
        val s = MainScreen()
        s.openTrip()
        s.push("Salvar em arquivo")
        val ask = shadowOf(s.activity).nextStartedActivityForResult
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, ask.intent.action)
        assertEquals("viagem_20261201_080000.gpx", ask.intent.getStringExtra(Intent.EXTRA_TITLE))
        val uri = Uri.parse("content://arquivos/viagem.gpx")
        val out = ByteArrayOutputStream()
        shadowOf(s.activity.contentResolver).registerOutputStream(uri, out)
        shadowOf(s.activity).receiveResult(ask.intent, Activity.RESULT_OK, Intent().setData(uri))
        assertTrue(s.until { ShadowToast.getTextOfLatestToast() == "Viagem salva" })
        assertTrue(out.toString().endsWith("</gpx>\n"))
        s.close()
    }

    @Test fun apagarPerguntaAntesEApagaSoAquela() {
        savedTrip()
        savedTrip("viagem_20261202_193000.csv")
        val s = MainScreen()
        s.openTrip(0)
        s.push("Apagar esta viagem")
        s.press(AlertDialog.BUTTON_NEGATIVE)
        assertEquals("apagou sem confirmar", 2, trips().size)
        s.openTrip(0)
        s.push("Apagar esta viagem")
        s.press(AlertDialog.BUTTON_POSITIVE)
        assertEquals(listOf("viagem_20261201_080000.csv"), trips().map { it.name })
        // volta para a lista, com a que sobrou; "Apagar todas" também pergunta
        assertTrue(rows(s).single().startsWith("01/12/2026 08:00"))
        s.press(AlertDialog.BUTTON_NEUTRAL)
        assertEquals(1, trips().size)
        s.press(AlertDialog.BUTTON_POSITIVE)
        assertEquals(0, trips().size)
        s.close()
    }

    @Test fun apagarAViagemDeAgoraComecaOutra() {
        val s = MainScreen()
        fun drive(from: Int) { for (i in from until from + 5) { s.gps(-30.0 + i * 10 / OsmMap.M_PER_DEG_LAT, -20.0, 36f, 0f); s.advance(950) } }
        drive(0)
        s.openList()
        assertTrue(rows(s).single(), "gravando" in rows(s).single())
        s.press(AlertDialog.BUTTON_NEUTRAL)
        s.press(AlertDialog.BUTTON_POSITIVE)
        assertEquals(0, trips().size)
        drive(5)
        assertEquals("a gravação parou", 5, TripLog.parse(trips().single().readText()).size)
        s.close()
    }
}
