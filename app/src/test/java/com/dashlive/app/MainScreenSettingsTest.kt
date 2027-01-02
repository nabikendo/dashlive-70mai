package com.dashlive.app

import android.app.AlertDialog
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.CompoundButton
import android.widget.RadioButton
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Os Ajustes de verdade: cada escolha guarda a sua chave, e só ao tocar em "Salvar". */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TABLET)
class MainScreenSettingsTest {
    private val prefs get() = RuntimeEnvironment.getApplication().getSharedPreferences("dashlive", Context.MODE_PRIVATE)

    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun views(s: MainScreen) = all(s.dialog!!.window!!.decorView)
    private inline fun <reified T : TextView> MainScreen.item(text: String): T =
        views(this).filterIsInstance<T>().firstOrNull { it.text.startsWith(text) }
            ?: throw AssertionError("não achei '$text' em ${views(this).filterIsInstance<TextView>().map { it.text }}")

    private fun MainScreen.open() { activity.findViewById<View>(R.id.btnSettings).performClick(); advance(200); assertNotNull(dialog) }
    private fun MainScreen.press(which: Int) {
        (dialog as androidx.appcompat.app.AlertDialog).getButton(which).performClick(); advance(200)
    }

    /** O valor de cada chave quando ninguém mexeu em nada. */
    private val defaults = mapOf<String, Any>(
        "adas_enabled" to false, "adas_fcw_enabled" to false, "adas_ldw_enabled" to false, "adas_clip" to true,
        "adas_sensitivity" to "MEDIUM", "adas_volume" to 60, "autoRear" to false, "autoRearHold" to 3,
        "economyMode" to false, "dynamicTheme" to true, "liquidGlass" to true, "startRoad" to true,
        "screenPrivacy" to false, "vibrateButtons" to true, "nightDim" to true, "autoRoad" to true,
        "autoUpdateCheck" to true, "biometricLock" to false, "language" to "system",
        "alert_speed_radar" to true, "alert_lead_moved" to true, "alert_car" to true, "alert_voice" to false,
    )

    @Test fun salvarSemMexerDeixaTudoNoPadrao() {
        val s = MainScreen()
        s.open(); s.press(AlertDialog.BUTTON_POSITIVE)
        for ((k, v) in defaults) assertEquals(k, v, prefs.all[k])
        assertNull("o endereço da câmera não devia ser gravado", prefs.all["ip"])
        s.close()
    }

    @Test fun cadaCaixaGuardaASuaChave() {
        val boxes = mapOf(
            "Aviso de colisão" to "adas_fcw_enabled", "Aviso de saída de faixa" to "adas_ldw_enabled", "Salvar o vídeo na galeria" to "adas_clip",
            "Mostrar a câmera de ré" to "autoRear", "Modo economia" to "economyMode", "Tema dinâmico" to "dynamicTheme",
            "Vidro nos cartões" to "liquidGlass", "Abrir na Estrada" to "startRoad", "Privacidade na tela" to "screenPrivacy",
            "Vibrar" to "vibrateButtons", "Baixar o brilho" to "nightDim", "Abrir a Estrada ao conectar" to "autoRoad",
            "Som do limite" to "alert_speed_radar", "Avisar quando o carro da frente" to "alert_lead_moved", "Avisar motor quente" to "alert_car",
            "Falar os avisos" to "alert_voice", "Verificar atualização" to "autoUpdateCheck", "Pedir biometria" to "biometricLock", "Forçar RTSP" to "tcp",
        )
        val s = MainScreen()
        s.open()
        for (text in boxes.keys) s.item<CheckBox>(text).performClick()
        s.item<RadioButton>("Alta").performClick()
        s.item<RadioButton>("Mais 10 s").performClick()
        s.press(AlertDialog.BUTTON_POSITIVE)
        for ((text, key) in boxes) assertEquals(text, !(defaults[key] as? Boolean ?: false), prefs.all[key])
        assertEquals(true, prefs.all["adas_enabled"])
        assertEquals("HIGH", prefs.all["adas_sensitivity"])
        assertEquals(10, prefs.all["autoRearHold"])
        // e o diálogo mostra o que ficou guardado
        s.open()
        for ((text, key) in boxes) assertEquals(text, prefs.all[key], s.item<CompoundButton>(text).isChecked)
        assertTrue(s.item<RadioButton>("Alta").isChecked)
        s.close()
    }

    @Test fun cancelarNaoGuardaNada() {
        val s = MainScreen()
        s.open()
        val before = prefs.all.toMap()
        s.item<CheckBox>("Aviso de colisão").performClick()
        s.item<CheckBox>("Modo economia").performClick()
        s.press(AlertDialog.BUTTON_NEGATIVE)
        assertEquals(before, prefs.all)
        s.close()
    }

    @Test fun enderecoDaCameraEPadrao() {
        val s = MainScreen()
        s.open()
        views(s).filterIsInstance<android.widget.EditText>().first().setText("10.0.0.7")
        s.press(AlertDialog.BUTTON_POSITIVE)
        assertEquals("10.0.0.7", prefs.all["ip"])
        s.open(); s.press(AlertDialog.BUTTON_NEUTRAL) // Câmera padrão
        assertEquals("", prefs.all["ip"])
        assertEquals("", prefs.all["custom"])
        assertEquals(false, prefs.all["tcp"])
        s.close()
    }

    /** Cada botão fecha os Ajustes e abre a sua tela. */
    @Test fun osBotoesAbremAsSuasTelas() {
        val titles = mapOf(
            "Buscar nos ajustes" to "Buscar nos ajustes", "Novidades" to StandardTexts.WHATS_NEW_TITLE,
            "Permissões explicadas" to "Permissões explicadas", "Privacidade" to StandardTexts.PRIVACY_TITLE,
            "Agradecimentos" to StandardTexts.CREDITS_TITLE, "Rever a introdução" to StandardTexts.ONBOARDING[0].first,
            "Enviar feedback" to "Enviar feedback", "Mapas offline" to "Mapas offline", "Android Auto" to "Android Auto no tablet",
        )
        val s = MainScreen()
        for ((button, title) in titles) {
            s.open()
            s.item<Button>(button).performClick(); s.advance(200)
            assertNotNull("'$button' não abriu nada", s.dialog)
            assertTrue("'$button' abriu ${views(s).filterIsInstance<TextView>().map { it.text }}", views(s).filterIsInstance<TextView>().any { it.text == title })
            s.dialog!!.dismiss(); s.advance(100)
        }
        s.close()
    }
}
