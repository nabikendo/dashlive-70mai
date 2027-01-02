package com.dashlive.app

import android.app.AlertDialog
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A tela principal de verdade, sem aparelho: abre, troca de tela, abre os menus, sai e volta. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TABLET)
class MainScreenTest {

    /** Todos os textos visíveis de uma tela ou diálogo. */
    private fun texts(v: View): List<String> = when {
        v is TextView -> listOf(v.text.toString())
        v is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun abreNaEstrada() {
        val s = MainScreen()
        assertEquals(View.VISIBLE, s.road.visibility)
        assertEquals("Vídeo", s.activity.findViewById<TextView>(R.id.lblRoad).text)
        s.close()
    }

    /** Todos os botões da barra inteiros na tela, cada um com área boa para o dedo. */
    private fun barFits() {
        val s = MainScreen()
        val d = s.activity.resources.displayMetrics.density
        val bar = s.activity.findViewById<ViewGroup>(R.id.dock)
        assertTrue("a barra passa da tela", bar.left >= 0 && bar.right <= (bar.parent as View).width)
        var x = 0
        for (v in (0 until bar.childCount).map(bar::getChildAt).filter { it.visibility == View.VISIBLE }) {
            assertTrue("${v.contentDescription ?: "relógio"}: ${v.left}..${v.right} de ${bar.width}", v.left >= x && v.right <= bar.width - bar.paddingRight)
            if (v is ViewGroup) assertTrue("${v.contentDescription}: ${v.width / d} dp", v.width >= 43.5 * d && v.height >= 43.5 * d)
            x = v.right
        }
        s.close()
    }
    @Test fun barraCabeNoTablet() = barFits()
    @Test @Config(qualifiers = PHONE) fun barraCabeNoCelular() = barFits()
    @Test @Config(qualifiers = "pt-rBR-w640dp-h800dp-288dpi") fun barraCabeNaMetadeDoTablet() = barFits()
    @Test @Config(qualifiers = "pt-rBR-w960dp-h600dp-land-240dpi") fun barraCabeNoTabletPequeno() = barFits()
    @Test @Config(qualifiers = "pt-rBR-w411dp-h384dp-450dpi") fun barraCabeNaMetadeDoCelular() = barFits()

    /** As boas-vindas e as novidades só contam como vistas quando a pessoa as fecha: a tela pode ser recriada antes. */
    private fun voltaAteFechar(title: String, prefs: Map<String, Any>, close: (MainScreen) -> Unit) {
        val s = MainScreen(prefs = prefs)
        val first = s.dialog
        s.item<TextView>(title)
        s.controller.recreate(); s.advance(300)
        assertNotSame("sumiu quando a tela foi recriada", first, s.dialog)
        s.item<TextView>(title)
        close(s)
        s.controller.recreate(); s.advance(300)
        assertNull("voltou depois de fechada", s.dialog)
        s.close()
    }

    @Test fun boasVindasPuladas() =
        voltaAteFechar(StandardTexts.ONBOARDING[0].first, mapOf("onboardingSeen" to false, "lastSeenVersion" to "")) { it.press(AlertDialog.BUTTON_NEGATIVE) }

    @Test fun boasVindasFechadasComVoltar() =
        voltaAteFechar(StandardTexts.ONBOARDING[0].first, mapOf("onboardingSeen" to false, "lastSeenVersion" to "")) { it.dialog!!.cancel(); it.advance(100) }

    @Test fun boasVindasAteOFim() =
        voltaAteFechar(StandardTexts.ONBOARDING[0].first, mapOf("onboardingSeen" to false, "lastSeenVersion" to "")) { s ->
            for ((title, _) in StandardTexts.ONBOARDING) { s.item<TextView>(title); s.press(AlertDialog.BUTTON_POSITIVE) }
        }

    @Test fun novidadesUmaVez() =
        voltaAteFechar(StandardTexts.WHATS_NEW_TITLE, mapOf("lastSeenVersion" to "1.0.0")) { it.press(AlertDialog.BUTTON_POSITIVE) }

    @Test fun trocaEntreEstradaEVideo() {
        val s = MainScreen()
        s.activity.findViewById<View>(R.id.btnRoad).performClick(); s.advance(200)
        assertEquals(View.GONE, s.road.visibility)
        s.activity.findViewById<View>(R.id.btnRoad).performClick(); s.advance(200)
        assertEquals(View.VISIBLE, s.road.visibility)
        s.close()
    }

    @Test fun ajustesAbremESalvam() {
        val s = MainScreen()
        s.activity.findViewById<View>(R.id.btnSettings).performClick(); s.advance(200)
        val d = s.dialog
        assertNotNull("o diálogo dos Ajustes não abriu", d)
        val all = texts(d!!.window!!.decorView)
        for (t in listOf("ASSISTÊNCIA AO MOTORISTA", "CÂMERA DE RÉ", "MAPA E VIAGENS", "OUTROS")) {
            assertTrue("faltou a seção $t em $all", t in all)
        }
        (d as androidx.appcompat.app.AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        s.advance(200)
        assertEquals(null, s.dialog)
        s.close()
    }

    @Test fun menuDeCamerasAbre() {
        val s = MainScreen()
        s.activity.findViewById<View>(R.id.btnChannel).performClick(); s.advance(200)
        assertNotNull(s.dialog)
        s.close()
    }

    @Test fun saiEVoltaSemFechar() {
        val s = MainScreen(demo = true)
        repeat(3) { s.leave(); s.advance(1000); s.comeBack(); s.advance(1000) }
        assertEquals(View.VISIBLE, s.road.visibility)
        s.close()
    }

    @Test @Config(sdk = [34], qualifiers = PHONE)
    fun noCelularSoABarraDeIcones() {
        val s = MainScreen()
        assertEquals(View.GONE, s.activity.findViewById<View>(R.id.sidePanel).visibility)
        assertEquals(View.GONE, s.activity.findViewById<View>(R.id.lblRoad).visibility)
        s.close()
    }
}
