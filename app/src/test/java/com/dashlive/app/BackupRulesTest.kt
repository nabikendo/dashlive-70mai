package com.dashlive.app

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

/** O backup do Google leva só os ajustes: nada de viagem nem de posição (é o que diz a tela Privacidade). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupRulesTest {
    private val app = RuntimeEnvironment.getApplication()
    private val settings get() = app.getSharedPreferences("dashlive", Context.MODE_PRIVATE)

    /** Regras do arquivo: "seção/tipo domínio:caminho". */
    private fun rules(id: Int): List<String> {
        val out = ArrayList<String>()
        val path = ArrayList<String>()
        app.resources.getXml(id).use { x ->
            while (x.next() != XmlPullParser.END_DOCUMENT) when (x.eventType) {
                XmlPullParser.START_TAG -> {
                    if (x.name == "include" || x.name == "exclude") {
                        out += "${path.last()}/${x.name} ${x.getAttributeValue(null, "domain")}:${x.getAttributeValue(null, "path")}"
                    }
                    path += x.name
                }
                XmlPullParser.END_TAG -> path.removeAt(path.size - 1)
            }
        }
        return out
    }

    @Test fun soOsAjustesVaoParaANuvem() {
        assertEquals(listOf("cloud-backup/include sharedpref:dashlive.xml"), rules(R.xml.data_extraction_rules))
        assertEquals(listOf("full-backup-content/include sharedpref:dashlive.xml"), rules(R.xml.backup_rules))
    }

    @Test fun aPosicaoFicaForaDosAjustes() {
        LastPosition(app).save(-10.5, -48.25, 0L)
        assertFalse("posição no arquivo que vai para o backup", settings.all.keys.any { it.startsWith("last") })
        val (lat, lon) = LastPosition(app).get()!!
        assertEquals(-10.5, lat, 1e-5); assertEquals(-48.25, lon, 1e-5)
    }

    @Test fun mudaAPosicaoAntigaDeLugar() {
        settings.edit().putFloat("lastLat", -7.5f).putFloat("lastLon", -47.5f).putBoolean("economyMode", true).commit()
        val p = LastPosition(app)
        assertEquals(-7.5, p.get()!!.first, 1e-5)
        assertFalse(settings.contains("lastLat") || settings.contains("lastLon"))
        assertTrue("perdeu um ajuste", settings.getBoolean("economyMode", false))
    }

    @Test fun semGpsNaoHaPosicao() = assertNull(LastPosition(app).get())

    @Test fun guardaNoMaximoUmaVezPorMinuto() {
        val p = LastPosition(app)
        p.save(-1.0, -2.0, 1_000L)
        p.save(-3.0, -4.0, 30_000L)
        assertEquals(-1.0, p.get()!!.first, 1e-5)
        p.save(-3.0, -4.0, 61_001L)
        assertEquals(-3.0, p.get()!!.first, 1e-5)
    }
}
