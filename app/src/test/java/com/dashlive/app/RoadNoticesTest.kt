package com.dashlive.app

import com.dashlive.app.Notice.Kind
import com.dashlive.app.OsmMap.Ahead
import com.dashlive.app.OsmMap.PointKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoadNoticesTest {
    private val n = RoadNotices()
    private var now = 0L

    private fun road(limit: Int? = null, turn: OsmMap.Turn? = null, vararg points: Ahead) =
        RouteTracker.Info("Avenida A", 2, limit, listOfNotNull(turn), points.toList())

    private fun look(kmh: Float?, road: RouteTracker.Info? = null, lead: Float? = null, stop: Boolean = false): RoadNotices.Now {
        now += 100
        return n.update(now, kmh, road, lead, stop)
    }

    private fun turn(dist: Float, radius: Float, right: Boolean = true) = OsmMap.Turn(dist, right, 40f, radius)

    @Test fun nadaAFrenteNaoAvisaNada() {
        val r = look(60f, road(80))
        assertNull(r.notice)
        assertTrue(r.cues.isEmpty())
        assertNull(look(null, null).notice)
    }

    @Test fun radarComOLimiteEUmSomSo() {
        val first = look(50f, road(60, null, Ahead(296f, PointKind.RADAR)))
        assertEquals(Notice(Kind.RADAR, "Radar em 300 m", "Limite 60 km/h"), first.notice)
        assertEquals(Beep.RADAR, first.cues.single().beep)
        assertEquals("Radar em 300 metros, limite 60", first.cues.single().phrase)
        val later = look(50f, road(60, null, Ahead(143f, PointKind.RADAR)))
        assertEquals("Radar em 140 m", later.notice!!.title)
        assertTrue(later.cues.isEmpty())
        assertEquals("o último número é 10", "Radar em 10 m", look(50f, road(60, null, Ahead(2f, PointKind.RADAR))).notice!!.title)
    }

    @Test fun radarAcimaDoLimiteEUrgente() {
        val r = look(72f, road(60, null, Ahead(200f, PointKind.RADAR)))
        assertTrue(r.notice!!.urgent)
        assertEquals("os dois sons, o radar primeiro", listOf(Beep.RADAR, Beep.LIMIT), r.cues.map { it.beep })
    }

    @Test fun radarSemLimiteNoMapa() {
        val r = look(50f, road(null, null, Ahead(120f, PointKind.RADAR)))
        assertNull(r.notice!!.detail)
        assertEquals("Radar em 100 metros", r.cues.single().phrase)
    }

    @Test fun acimaDoLimiteApareceESaiEFalaSoNaPrimeiraVez() {
        val first = look(70f, road(60))
        assertEquals(Notice(Kind.OVER_LIMIT, "Acima do limite", "Máximo 60 km/h", urgent = true), first.notice)
        assertEquals("Acima do limite de 60", first.cues.single().phrase)
        var beeps = 0
        repeat(100) { // 10 s acima do limite
            val r = look(70f, road(60))
            for (c in r.cues) { beeps++; assertNull("de novo, só bipe", c.phrase) }
            if (it > 60) assertNull("a faixa não fica para sempre", r.notice)
        }
        assertEquals(2, beeps)
        assertTrue("a placa e a velocidade continuam em vermelho", n.overLimit)
        look(58f, road(60))
        assertFalse(n.overLimit)
    }

    @Test fun curvaSoQuandoApertadaParaAVelocidade() {
        // raio de 100 m: a 40 km/h é confortável (1,2 m/s²); a 60, não (2,8); a 72, é fechada (4)
        assertNull(look(40f, road(null, turn(60f, 100f))).notice)
        assertEquals(Notice(Kind.CURVE_RIGHT, "Curva à direita", "em 60 m"), look(60f, road(null, turn(60f, 100f))).notice)
        assertEquals(
            Notice(Kind.CURVE_LEFT, "Curva fechada à esquerda", "em 60 m", urgent = true),
            look(72f, road(null, turn(60f, 100f, right = false))).notice,
        )
    }

    /** Uma curva larga logo antes não esconde a fechada que vem depois. */
    @Test fun avisaDaCurvaFechadaQueVemDepoisDeUmaLarga() {
        val info = RouteTracker.Info("Rua A", 1, null, listOf(turn(30f, 300f, right = false), turn(90f, 70f)), emptyList())
        assertEquals("Curva fechada à direita", look(60f, info).notice!!.title)
    }

    @Test fun curvaLongeOuParadoNaoAvisa() {
        assertNull("a mais de 7 s", look(60f, road(null, turn(150f, 60f))).notice)
        assertNull("devagar", look(15f, road(null, turn(20f, 10f))).notice)
        assertNull("na curva não diz a distância", look(60f, road(null, turn(5f, 60f))).notice!!.detail)
    }

    /** A velocidade treme em volta do ponto em que a curva passa a interessar: o aviso não pisca. */
    @Test fun avisoDeCurvaNaoPisca() {
        var changes = 0
        var was = false
        repeat(100) {
            val on = look(if (it % 2 == 0) 51.5f else 49.5f, road(null, turn(60f, 100f))).notice != null
            if (on != was) changes++
            was = on
        }
        assertEquals(1, changes)
    }

    @Test fun lombadaPertoEAndando() {
        val bump = road(null, null, Ahead(80f, PointKind.BUMP))
        assertEquals(Notice(Kind.BUMP, "Lombada em 80 m"), look(60f, bump).notice)
        assertTrue("sem som", look(60f, bump).cues.isEmpty())
        assertNull("a 30 km/h, 80 m ainda é longe", look(30f, bump).notice)
        assertNull("semáforo e faixa de pedestre não enchem a tela", look(60f, road(null, null, Ahead(50f, PointKind.SIGNAL), Ahead(40f, PointKind.CROSSING))).notice)
    }

    @Test fun pareSomeDepoisDeParar() {
        assertEquals(Notice(Kind.STOP, "PARE", "placa à frente", urgent = true), look(30f, stop = true).notice)
        assertNull(look(2f, stop = true).notice)
    }

    @Test fun oCarroDaFrenteAndou() {
        repeat(50) { assertNull(look(0f, lead = 6f).notice) }
        val cues = ArrayList<Cue>()
        var shown = 0
        for (i in 0 until 80) {
            val r = look(0f, lead = 6f + i * 0.2f)
            cues += r.cues
            if (r.notice?.kind == Kind.LEAD_MOVED) shown++
        }
        assertEquals("O carro da frente andou", cues.single().phrase)
        assertEquals("5 s na tela", 50f, shown.toFloat(), 3f)
        // com o aviso na tela, você também anda: some
        repeat(30) { look(20f, lead = 15f) }
        repeat(40) { look(0f, lead = 5f) }
        var on = false
        for (i in 0 until 40) on = look(0f, lead = 5f + i * 0.3f).notice != null || on
        assertTrue(on)
        assertNull(look(8f, lead = 15f).notice)
    }

    @Test fun umAvisoPorVezDoMaisAoMenosImportante() {
        val all = road(60, turn(60f, 60f), Ahead(70f, PointKind.BUMP), Ahead(200f, PointKind.RADAR))
        assertEquals(Kind.STOP, look(70f, all, stop = true).notice!!.kind)
        assertEquals(Kind.RADAR, look(70f, all).notice!!.kind)
        val noRadar = road(60, turn(60f, 60f), Ahead(70f, PointKind.BUMP))
        assertEquals(Kind.OVER_LIMIT, look(70f, noRadar).notice!!.kind)
        repeat(70) { look(70f, noRadar) }
        assertEquals(Kind.CURVE_RIGHT, look(70f, noRadar).notice!!.kind)
        assertEquals(Kind.BUMP, look(70f, road(60, null, Ahead(70f, PointKind.BUMP))).notice!!.kind)
    }
}
