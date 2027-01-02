package com.dashlive.app

import android.net.ConnectivityManager
import androidx.appcompat.app.AlertDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.io.IOException

/** Ajustes → Mapas offline, na tela de verdade. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = TABLET)
class OfflineMapsScreenTest {
    private val app = RuntimeEnvironment.getApplication()
    private val store get() = PackStore(File(app.filesDir, "osm_pack").apply { mkdirs() })
    private val plan = PackStore.plan(OsmPacks.Region("R1", "Cidade", -30.0, -20.0, -30.045, -20.045, -29.955, -19.955))
    private fun piece(c: DoubleArray) =
        """{"elements":[{"type":"way","id":${c.contentHashCode()},"nodes":[1,2],"tags":{"highway":"residential"},"geometry":[{"lat":${c[0]},"lon":${c[1]}},{"lat":${c[2]},"lon":${c[3]}}]}]}"""

    private fun MainScreen.list(): List<String> {
        activity.road.showOfflineMaps(); advance(200)
        val l = (dialog as AlertDialog).listView
        return (0 until l.count).map { l.getItemAtPosition(it).toString() }
    }
    private fun MainScreen.pick(i: Int) { shadowOf((dialog as AlertDialog).listView).performItemClick(i); advance(200) }
    private fun MainScreen.options(): List<String> = (dialog as AlertDialog).listView.let { l -> (0 until l.count).map { l.getItemAtPosition(it).toString() } }

    /** Antes o mapa era apagado para depois baixar: sem internet, a pessoa ficava sem nenhum. */
    @Test fun atualizarSemInternetNaoApagaOMapa() {
        store.download(plan, ::piece, { false }) { _, _, _ -> }
        val s = MainScreen()
        s.activity.getSystemService(ConnectivityManager::class.java).let { shadowOf(it).clearAllNetworks() }
        OsmPacks.delete(app, "outro") // esquece a lista de outro teste
        assertTrue(s.list().single().startsWith("Cidade — 4 ruas"))
        s.pick(0)
        assertEquals(listOf("Atualizar", "Apagar"), s.options())
        s.pick(0)
        assertTrue("o aviso de sem internet não veio", s.until { ShadowToast.getTextOfLatestToast().orEmpty().startsWith("Sem internet") })
        assertTrue("o mapa sumiu", store.list().single().complete)
        assertNotNull(OsmPacks.find(app, -30.0, -20.0))
        s.close()
    }

    @Test fun atualizacaoParadaApareceEOfereceContinuar() {
        store.download(plan, ::piece, { false }) { _, _, _ -> }
        var n = 0
        runCatching { store.download(plan, { c -> if (++n > 3) throw IOException("502"); piece(c) }, { false }) { _, _, _ -> } }
        OsmPacks.delete(app, "outro")
        val s = MainScreen()
        val row = s.list().single()
        assertTrue(row, row.endsWith("atualização parada (3 de 4)"))
        s.saveDialog("tablet_mapas")
        s.pick(0)
        assertEquals(listOf("Continuar a atualização", "Apagar"), s.options())
        s.close()
    }
}
