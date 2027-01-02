package com.dashlive.app

import android.Manifest
import android.content.Context
import android.graphics.SurfaceTexture
import android.view.TextureView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch

/** Troca de lente na tela de verdade, com uma A200 de mentira respondendo por HTTP. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TABLET)
class MainScreenLensTest {
    private val camera = FakeCamera()

    @After fun close() = camera.close()

    private fun open(vararg prefs: Pair<String, Any>) = MainScreen(prefs = mapOf<String, Any>("ip" to camera.address) + prefs).also {
        it.advance(4_100) // o app espera 4 s pelo aviso de Wi-Fi antes de tentar a câmera
        assertTrue("o app não falou com a câmera", it.until { camera.lenses.isNotEmpty() })
    }

    /** Anda o relógio até a câmera receber mais [n] trocas; devolve as trocas recebidas. */
    private fun MainScreen.nextSwitches(n: Int): List<Boolean> {
        val from = camera.lenses.size
        repeat(n) { i ->
            advance(3_000)
            assertTrue("faltou a troca ${i + 1}", until(2_000) { camera.lenses.size > from + i })
        }
        return camera.lenses.subList(from, from + n).toList()
    }

    @Test fun revezaComAEstradaAbertaEDepoisDeSairEVoltar() {
        val s = open("altLens" to true, "altSeconds" to 3)
        assertEquals("a Estrada devia estar aberta", android.view.View.VISIBLE, s.road.visibility)
        assertEquals(listOf(true, false, true), s.nextSwitches(3))

        s.leave()
        assertTrue("a câmera ficou na traseira", s.until { !camera.rear })
        val n = camera.lenses.size
        s.advance(20_000)
        assertEquals("trocou de lente com o app fechado", n, camera.lenses.size)

        s.comeBack()
        s.advance(4_100)
        assertTrue(s.until { camera.lenses.size > n })
        assertEquals(listOf(true, false), s.nextSwitches(2))
        s.close()
    }

    @Test fun semRevezamentoALenteNaoMuda() {
        val s = open()
        s.advance(30_000)
        assertEquals(listOf(false), camera.lenses.toList())
        s.close()
    }

    @Test fun aEscolhaDaTraseiraValeNoInicio() {
        val s = open("rearLens" to true)
        assertEquals(listOf(true), camera.lenses.toList())
        assertTrue(s.activity.findViewById<TextView>(R.id.mainLabel).text.contains("Traseira"))
        s.close()
    }

    /** Sair do app com um pedido no meio do caminho não pode abrir o vídeo em segundo plano. */
    @Test fun sairLogoDepoisDeAbrirNaoDeixaNadaRodando() {
        val s = MainScreen(prefs = mapOf("ip" to camera.address, "altLens" to true, "altSeconds" to 3))
        s.advance(4_000)
        s.leave()
        s.advance(30_000)
        Thread.sleep(200)
        s.advance(30_000)
        assertFalse(camera.rear)
        assertTrue("seguiu trocando com o app fechado: ${camera.lenses}", camera.lenses.size <= 1)
        s.close()
    }

    /** A A200 ainda não respondeu e a pessoa troca para a câmera do celular: a resposta atrasada não abre o vídeo por cima. */
    @Test fun respostaAtrasadaDaA200NaoAbreOVideoPorCimaDoCelular() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.CAMERA)
        val answer = CountDownLatch(1)
        camera.hold = answer
        val s = open()
        s.activity.findViewById<TextureView>(R.id.textureView).setSurfaceTexture(SurfaceTexture(0))
        s.tap(R.id.btnChannel)
        val menu = (s.dialog as AlertDialog).listView
        shadowOf(menu).performItemClick((0 until menu.count).first { "Celular" in menu.getItemAtPosition(it).toString() })
        s.advance(200)
        fun title() = s.text(R.id.title)
        assertEquals("Câmera do celular", title())
        answer.countDown()
        val covered = s.until(1_500) { title() != "Câmera do celular" }
        assertFalse("abriu o vídeo da A200 por cima: ${title()}", covered)
        s.close()
    }

    /** As duas chaves do menu continuam sendo as mesmas (vale para quem já usava). */
    @Test fun guardaAEscolhaNasMesmasChaves() {
        val s = open()
        s.activity.lens.alternate(10)
        val p = RuntimeEnvironment.getApplication().getSharedPreferences("dashlive", Context.MODE_PRIVATE)
        assertTrue(p.getBoolean("altLens", false))
        assertEquals(10, p.getInt("altSeconds", 0))
        s.activity.lens.choose(rear = true)
        assertFalse(p.getBoolean("altLens", true))
        assertTrue(p.getBoolean("rearLens", false))
        s.close()
    }
}
