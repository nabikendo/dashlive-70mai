package com.dashlive.app

import android.app.AlertDialog
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
        for (t in listOf("ASSISTÊNCIA AO MOTORISTA", "CÂMERA DE RÉ", "MAPA DA ESTRADA", "OUTROS")) {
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
