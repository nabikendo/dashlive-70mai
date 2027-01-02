package com.dashlive.app

import android.content.Context
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LensControlTest {
    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("lente", Context.MODE_PRIVATE)
    /** Lentes pedidas à câmera (true = traseira). */
    private val sent = ArrayList<Boolean>()
    private var ok = true
    private var switches = 0

    /** Fila de pedidos: [hold] segura os pedidos para responder depois. */
    private val queue = ArrayList<Runnable>()
    private var hold = false
    private val worker = object : AbstractExecutorService() {
        private var down = false
        override fun execute(r: Runnable) { if (hold) queue += r else r.run() }
        override fun shutdown() { down = true }
        override fun shutdownNow() = emptyList<Runnable>().also { down = true }
        override fun isShutdown() = down
        override fun isTerminated() = down
        override fun awaitTermination(t: Long, u: TimeUnit) = true
    }

    private val lens = LensControl(prefs, worker, command = { r -> sent += r; { ok } }, onSwitch = { switches++ })

    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private fun start() { lens.start {}; advance(LensControl.SETTLE_MS) }

    @Test fun comecaNaEscolhidaEEsperaAImagemChegar() {
        var opened = false
        lens.start { opened = true }
        assertEquals(listOf(false), sent)
        assertFalse(lens.frontSure)
        assertNull("a câmera podia estar na outra", lens.rearFrame)
        advance(1)
        assertTrue(opened)
        advance(LensControl.SETTLE_MS)
        assertTrue(lens.frontSure)
        assertEquals(false, lens.rearFrame)
    }

    @Test fun revezaNoTempoCerto() {
        lens.alternate(5)
        start()
        sent.clear()
        advance(21_000)
        assertEquals(listOf(true, false, true, false), sent)
    }

    /** Era um defeito: com a traseira escolhida, as fases da frontal também contavam como traseira. */
    @Test fun revezaTambemComATraseiraEscolhida() {
        lens.choose(rear = true)
        lens.alternate(5)
        start()
        assertEquals(listOf(true), sent)
        assertFalse(lens.frontSure)
        advance(5_000)
        assertEquals(listOf(true, false), sent)
        assertTrue(lens.frontSure)
        assertEquals(false, lens.rearFrame)
    }

    /** Logo depois da troca o quadro na tela ainda é da lente de antes: não vai para os avisos. */
    @Test fun depoisDaTrocaOsAvisosEsperamAImagemDaFrente() {
        lens.alternate(5)
        start() // 1,8 s
        advance(3_300) // foi para a traseira
        assertEquals(true, lens.rear)
        assertFalse(lens.frontSure)
        assertEquals("a imagem ainda é a da frente", false, lens.rearFrame)
        advance(900)
        assertNull(lens.rearFrame)
        advance(1_000)
        assertEquals(true, lens.rearFrame)
        advance(3_000) // voltou para a frontal
        assertEquals(false, lens.rear)
        assertFalse("a imagem ainda é a da traseira", lens.frontSure)
        advance(LensControl.SETTLE_MS)
        assertTrue(lens.frontSure)
        assertEquals(3, switches)
    }

    @Test fun aoPararDeixaALenteEscolhida() {
        lens.alternate(5)
        start()
        advance(4_000)
        assertEquals(listOf(false, true), sent)
        lens.stop()
        assertEquals(listOf(false, true, false), sent)
        advance(60_000)
        assertEquals("continuou trocando com o vídeo parado", 3, sent.size)
        start()
        advance(4_000)
        assertEquals("não retomou na volta", listOf(false, true, false, false, true), sent)
    }

    @Test fun aSetaMostraARePeloTempoEscolhido() {
        prefs.edit().putBoolean("autoRear", true).putInt("autoRearHold", 3).commit()
        start()
        lens.onTurnSignal(true); advance(4_000)
        assertEquals(true, lens.rearFrame)
        lens.onTurnSignal(false); advance(2_000)
        assertTrue(lens.rear)
        lens.onTurnSignal(true); advance(2_000) // ligou de novo antes de acabar o tempo
        assertTrue(lens.rear)
        lens.onTurnSignal(false); advance(3_100)
        assertFalse(lens.rear)
        assertEquals(listOf(false, true, false), sent)
    }

    /** Revezando com a seta ligada: fica na de ré, sem brigar com o revezamento. */
    @Test fun aSetaGanhaDoRevezamento() {
        prefs.edit().putBoolean("autoRear", true).putInt("autoRearHold", 0).commit()
        lens.alternate(3)
        start()
        lens.onTurnSignal(true)
        advance(10_000)
        assertEquals(listOf(false, true), sent)
    }

    @Test fun aSetaNaoFazNadaSeAOpcaoEstaDesligada() {
        start()
        lens.onTurnSignal(true); advance(1_000); lens.onTurnSignal(false); advance(10_000)
        assertEquals(listOf(false), sent)
    }

    @Test fun corrigeQuandoOutroAppTrocaALente() {
        start()
        lens.onCameraState(rearActive = true, stamp = lens.stamp())
        assertEquals(listOf(false, false), sent)
        assertFalse("o que está na tela é a traseira", lens.frontSure)
        advance(LensControl.SETTLE_MS)
        assertTrue(lens.frontSure)
    }

    /** Resposta lida antes de um pedido novo não vale: a lente já é outra. */
    @Test fun ignoraEstadoLidoAntesDaTroca() {
        start()
        val old = lens.stamp()
        lens.choose(rear = true)
        advance(1)
        lens.onCameraState(rearActive = false, stamp = old)
        assertEquals(listOf(false, true), sent)
    }

    /** O pedido falhou: não se sabe a lente, então os avisos esperam a câmera dizer. */
    @Test fun naDuvidaNaoAvisa() {
        lens.choose(rear = true)
        start()
        ok = false
        lens.choose(rear = false)
        advance(10_000)
        assertFalse(lens.frontSure)
        ok = true
        lens.onCameraState(rearActive = false, stamp = lens.stamp()) // tinha trocado, só a resposta se perdeu
        assertTrue(lens.frontSure)
    }

    /** Câmera que não conhece o comando (outro modelo): segue como frontal. */
    @Test fun semOComandoSegueComoFrontal() {
        ok = false
        start()
        assertTrue(lens.frontSure)
    }

    @Test fun semTraseiraLigadaNaoReveza() {
        lens.alternate(3)
        start()
        lens.rearConnected = false
        advance(20_000)
        assertEquals(listOf(false), sent)
        assertTrue(lens.frontSure)
    }

    @Test fun comACameraDoCelularNaoHaLente() {
        lens.choose(rear = true)
        lens.available = false
        start()
        assertEquals(emptyList<Boolean>(), sent)
        assertTrue(lens.frontSure)
        assertEquals(false, lens.rearFrame)
    }

    /** A resposta da câmera demora: nada é dado como certo enquanto ela não chega. */
    @Test fun pedidoSemRespostaNaoContaComoTrocado() {
        start()
        hold = true
        lens.choose(rear = true)
        advance(5_000)
        assertNull(lens.rearFrame)
        assertFalse(lens.frontSure)
        queue.forEach { it.run() }
        advance(LensControl.SETTLE_MS + 1)
        assertEquals(true, lens.rearFrame)
    }

    /** Mudou de ideia antes de a câmera responder: vale o último pedido. */
    @Test fun desistirNoMeioDaTrocaVoltaParaACerta() {
        start()
        hold = true
        lens.alternate(3); advance(3_000) // a troca para a traseira está a caminho
        lens.stop()
        assertEquals(listOf(false, true, false), sent)
        queue.forEach { it.run() }
        advance(LensControl.SETTLE_MS + 1)
        assertEquals(false, lens.rearFrame)
    }

    @Test fun depoisDeFecharNaoMandaMaisNada() {
        start()
        lens.close()
        val n = sent.size
        lens.choose(rear = true)
        advance(10_000)
        assertEquals(n, sent.size)
    }
}
