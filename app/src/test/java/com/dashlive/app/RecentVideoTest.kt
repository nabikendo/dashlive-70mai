package com.dashlive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentVideoTest {
    private val sps = byteArrayOf(0x67, 1)
    private val pps = byteArrayOf(0x68, 1)
    private val v = RecentVideo()
    private var now = 1_000L
    private var rtp = 0xFFFF_F000L // dá a volta nos 32 bits logo no começo

    /** [seconds] s a 30 quadros/s, com um quadro-chave por segundo. */
    private fun play(seconds: Int, size: Int = 1000, into: RecentVideo = v, ticks: Long = 3000, sps: ByteArray = this.sps) = repeat(seconds * 30) { i ->
        into.add(ByteArray(size), key = i % 30 == 0, rtp = rtp, sps, pps, nowMs = now)
        now += if (i % 3 == 0) 34 else 33
        rtp = (rtp + ticks) and 0xFFFFFFFFL
    }

    private fun clip() = v.last(30_000, now)

    @Test fun guardaPeloMenos30SegundosENaoMuitoMais() {
        play(100)
        val c = clip()!!
        assertTrue(c.frames[0].key)
        assertEquals(0L, c.frames[0].timeUs)
        assertTrue("${c.frames.size} quadros", c.frames.size in 900..932)
        assertTrue("${c.seconds} s", c.seconds in 30..31)
        // ritmo certo, mesmo com o relógio da câmera dando a volta
        assertTrue(c.frames.zipWithNext { a, b -> b.timeUs - a.timeUs }.all { it in 33_000..33_400 })
    }

    @Test fun antesDe30SegundosSaiOQueHouver() {
        play(4)
        assertEquals(120, clip()!!.frames.size)
        assertEquals(4, clip()!!.seconds)
    }

    @Test fun comecaNumQuadroChave() {
        repeat(10) { v.add(ByteArray(10), key = false, rtp, sps, pps, now) }
        assertNull(clip())
        play(1)
        assertEquals(30, clip()!!.frames.size)
    }

    @Test fun semVideoRecenteNaoHaOQueSalvar() {
        assertNull(clip())
        play(40)
        now += 31_000 // o vídeo caiu há mais de 30 s
        assertNull(clip())
    }

    @Test fun quedaDaConexaoMantemOQueJaChegouEOTempoParado() {
        play(20)
        now += 5_000
        rtp = 123_456 // conexão nova, relógio novo
        play(3)
        val c = clip()!!
        assertEquals(28, c.seconds)
        val jump = c.frames.zipWithNext { a, b -> b.timeUs - a.timeUs }.max()
        assertTrue("$jump", jump in 5_000_000..5_100_000)
    }

    @Test fun relogioDaCameraForaDoPadrao() {
        play(40, ticks = 33) // milissegundos em vez de 1/90.000 s
        assertTrue("${clip()!!.seconds} s", clip()!!.seconds in 30..31)
        rtp = 0
        v.clear()
        play(40, ticks = 0) // relógio parado
        assertTrue("${clip()!!.seconds} s", clip()!!.seconds in 30..31)
    }

    @Test fun outroFormatoDeVideoRecomeca() {
        play(20)
        play(2, sps = byteArrayOf(0x67, 2))
        assertEquals(60, clip()!!.frames.size)
    }

    @Test fun cameraPesadaNaoEncheAMemoria() {
        val small = RecentVideo(maxBytes = 2_000_000)
        play(30, size = 10_000, into = small)
        val bytes = small.last(30_000, now)!!.frames.sumOf { it.bytes.size }
        assertTrue("$bytes", bytes in 1_500_000..2_000_000)
        small.add(ByteArray(3_000_000), key = true, rtp, sps, pps, now)
        assertNull(small.last(30_000, now))
        play(1, into = small)
        assertNotNull(small.last(30_000, now))
    }
}
