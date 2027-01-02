package com.dashlive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoadAlertsTest {

    @Test fun speedAlarmFiresOnceThenRepeats() {
        val a = SpeedAlarm(repeatMs = 5000L)
        assertFalse(a.update(0L, 60f, 60))          // dentro do limite + folga de 3
        assertTrue(a.update(1000L, 65f, 60))        // passou da folga: bipa
        assertFalse(a.update(3000L, 66f, 60))       // ainda acima, mas cedo
        assertTrue(a.update(6500L, 66f, 60))        // depois de 5 s, bipa de novo
    }

    @Test fun speedAlarmRearmsAfterSlowingDown() {
        val a = SpeedAlarm(repeatMs = 5000L)
        assertTrue(a.update(0L, 70f, 60))
        assertFalse(a.update(1000L, 50f, 60))      // voltou abaixo: rearma
        assertTrue(a.update(1500L, 70f, 60))       // passou de novo: bipa logo
    }

    /** Andar em volta da folga (62 a 65 num limite de 60) apitava a cada vez que passava dela. */
    @Test fun emVoltaDaFolgaNaoFicaApitando() {
        val a = SpeedAlarm()
        var beeps = 0
        for (t in 0L until 60_000L step 250L) if (a.update(t, if (t / 1000 % 2 == 0L) 64f else 62f, 60)) beeps++
        assertEquals("um na passagem e depois um a cada 5 s ou mais", 10f, beeps.toFloat(), 2f)
        val b = SpeedAlarm()
        beeps = 0
        for (t in 0L until 60_000L step 250L) if (b.update(t, if (t < 1000) 64f else 62f, 60)) beeps++
        assertEquals("só passou da folga uma vez", 1, beeps)
        assertTrue("62 ainda é acima do limite", b.count == 1)
    }

    @Test fun contaAPassagemDeNovoQuandoOLimiteMuda() {
        val a = SpeedAlarm()
        assertTrue(a.update(0L, 75f, 60)); assertEquals(1, a.count)
        assertTrue(a.update(5_000L, 75f, 60)); assertEquals(2, a.count)
        assertFalse("nunca dois sons em menos de 5 s", a.update(6_000L, 75f, 40))
        assertTrue(a.update(10_000L, 75f, 40)); assertEquals("limite novo: passagem nova", 1, a.count)
        a.update(11_000L, 75f, null)
        assertEquals(0, a.count)
    }

    @Test fun semVelocidadePorUmInstanteNaoRearma() {
        val a = SpeedAlarm()
        assertTrue(a.update(0L, 70f, 60))
        assertFalse(a.update(1_000L, null, 60))
        assertFalse(a.update(2_000L, 70f, 60))
    }

    @Test fun speedAlarmIgnoresUnknownSpeedOrLimit() {
        val a = SpeedAlarm()
        assertFalse(a.update(0L, null, 60))
        assertFalse(a.update(0L, 120f, null))
    }

    @Test fun radarAlarmFiresOncePerApproach() {
        val r = RadarAlarm(warnM = 300f, clearM = 350f)
        assertFalse(r.update(null))
        assertFalse(r.update(400f))
        assertTrue(r.update(290f))                 // entrou nos 300 m
        assertFalse(r.update(250f))                // já avisou
        assertFalse(r.update(330f))                // ainda perto, sem sair da faixa de rearme
        assertFalse(r.update(400f))                // saiu: rearma
        assertTrue(r.update(280f))                 // nova aproximação: avisa de novo
    }

    @Test fun doisRadaresSeguidosAvisamDuasVezes() {
        val r = RadarAlarm()
        var alerts = 0
        // radares em 300 m e em 480 m; o carro vai de 0 a 500 m
        for (x in 0..500 step 4) {
            val next = listOf(300, 480).firstOrNull { it > x }?.let { (it - x).toFloat() }?.takeIf { it <= 300f }
            if (r.update(next)) alerts++
        }
        assertEquals(2, alerts)
    }

    /** O GPS corrige a posição uns metros para trás: continua sendo o mesmo radar. */
    @Test fun correcaoDoGpsNaoViraOutroRadar() {
        val r = RadarAlarm()
        assertTrue(r.update(60f))
        for (d in listOf(45f, 38f, 52f, 41f, 30f, 44f, 20f, 8f, 25f)) assertFalse("a $d m", r.update(d))
    }

    // ---------------------------------------------------------------- o carro da frente andou

    /** Roda [seconds] s a 10 por segundo; [lead] = distância do carro da frente no instante t (s). */
    private fun LeadMoved.run(seconds: Int, from: Long = 0L, kmh: Float? = 0f, lead: (Float) -> Float?): Int =
        (0 until seconds * 10).count { update(from + it * 100L, kmh, lead(it / 10f)) }

    @Test fun avisaUmaVezQuandoOCarroDaFrenteAnda() {
        val l = LeadMoved()
        // parado 5 s a 6 m; depois sai acelerando a 1,5 m/s²
        assertEquals(1, l.run(15) { t -> 6f + if (t < 5f) 0f else 0.75f * (t - 5f) * (t - 5f) })
        // você anda, para de novo atrás dele e ele sai outra vez
        assertEquals(0, l.run(5, from = 15_000L, kmh = 20f) { 8f })
        assertEquals(1, l.run(15, from = 20_000L) { t -> 5f + if (t < 4f) 0f else 1.5f * (t - 4f) })
    }

    @Test fun oCarroDaFrenteSumirNaoConta() {
        assertEquals(0, LeadMoved().run(15) { t -> if (t < 5f) 6f else null })
        // pisca: some e volta no mesmo lugar
        assertEquals(0, LeadMoved().run(30) { t -> if (t.toInt() % 3 == 2) null else 6f })
    }

    @Test fun tremorDaDistanciaNaoConta() {
        val noise = java.util.Random(7)
        assertEquals(0, LeadMoved().run(120) { 7f + noise.nextGaussian().toFloat() * 0.5f })
    }

    @Test fun andandoOuSemVelocidadeNaoAvisa() {
        fun lead(t: Float) = 6f + if (t < 5f) 0f else 2f * (t - 5f)
        assertEquals(0, LeadMoved().run(15, kmh = 12f, lead = ::lead))
        assertEquals(0, LeadMoved().run(15, kmh = null, lead = ::lead))
    }

    @Test fun carroLongeNaoEFila() {
        assertEquals(0, LeadMoved().run(15) { t -> 25f + if (t < 5f) 0f else 3f * (t - 5f) })
    }

    @Test fun andouUmPoucoEParouNaFilaNaoAvisa() {
        assertEquals(0, LeadMoved().run(20) { t -> if (t < 5f) 5f else minOf(5f + (t - 5f), 7.5f) })
    }

    @Test fun placaDePareSoDepoisDeVistaDuasVezes() {
        val s = StopSign()
        assertFalse(s.ahead(0L))
        s.seen(10_000L)
        assertFalse("uma vez só pode ser engano", s.ahead(10_100L))
        s.seen(13_000L)
        assertFalse("três segundos depois é outro engano", s.ahead(13_100L))
        s.seen(13_400L)
        assertTrue(s.ahead(14_000L))
        assertFalse("já passou", s.ahead(16_000L))
    }

    @Test fun tripSummaryCountsDistanceStopAndAverage() {
        // 0,001° de longitude no equador ≈ 111 m: dois trechos andados a 80 km/h
        val pts = listOf(
            TripPoint(0L, 0.0, 0.0, 0f, null),
            TripPoint(1000L, 0.0, 0.0, 0f, null),     // parado 1 s
            TripPoint(2000L, 0.0, 0.001, 80f, null),  // andou ~111 m
            TripPoint(3000L, 0.0, 0.002, 80f, null),  // andou ~111 m
        )
        val s = TripLog.summary(pts)
        assertEquals(222.0, s.distanceM, 3.0)
        assertEquals(1000L, s.stoppedMs)
        assertEquals(2000L, s.movingMs)
        assertEquals(80f, s.maxKmh, 0.01f)
        assertEquals(266f, s.avgKmh, 5f)          // 222 m em 3 s
    }

    @Test fun gpsSpeedDropsStandingNoise() {
        assertEquals(0f, GpsSpeed.kmh(1.0f, null, 5f), 0.001f)       // 3,6 km/h parado: 0
        assertEquals(0f, GpsSpeed.kmh(2.5f, 3.0f, 5f), 0.001f)       // erro maior que o valor: 0
        assertEquals(0f, GpsSpeed.kmh(2.5f, 0.5f, 40f), 0.001f)      // posição ruim e devagar: 0
        assertEquals(36f, GpsSpeed.kmh(10f, 0.8f, 8f), 0.001f)       // andando de verdade
        assertEquals(36f, GpsSpeed.kmh(10f, null, null), 0.001f)
    }

    @Test fun tripSummaryIgnoresGpsDriftWhileStopped() {
        // parado 20 s com o GPS "andando" ~22 m: não soma distância
        val pts = listOf(
            TripPoint(0L, 0.0, 0.0, 0f, null),
            TripPoint(10_000L, 0.0001, 0.0, 0f, null),
            TripPoint(20_000L, 0.0002, 0.0, 0f, null),
        )
        val s = TripLog.summary(pts)
        assertEquals(0.0, s.distanceM, 0.001)
        assertEquals(20_000L, s.stoppedMs)
        assertEquals(0f, s.avgKmh, 0.001f)
    }
}
