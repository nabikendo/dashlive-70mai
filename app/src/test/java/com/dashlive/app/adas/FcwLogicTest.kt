package com.dashlive.app.adas

import com.dashlive.app.EgoSpeed
import com.dashlive.app.Kind
import com.dashlive.app.Tracked
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FcwLogicTest {
    /** Objeto a [d] metros (na hora da imagem), chegando a [closing] m/s. */
    private fun at(
        d: Float, closing: Float? = 0f, kind: Kind = Kind.CAR, x: Float = 0f, err: Float = 0f, passes: Float? = null,
        oncoming: Boolean = false, current: Boolean = true, confirmed: Boolean = true,
    ) = Tracked(1, kind, 0.4f, 0.4f, 0.6f, 0.6f, d, x, closing, err, passes, oncoming = oncoming, current = current, confirmed = confirmed)

    /** Aviso com a velocidade do carro já conhecida há alguns segundos. */
    private class Sim(kmh: Float?, delay: Float = 0f, sens: Sensitivity = Sensitivity.MEDIUM) {
        val logic = FcwLogic().apply { delayS = delay; sensitivity = sens }
        val ego = EgoSpeed()
        var now = 10_000L
        var kmh = kmh
        init { for (t in 6000L..9900L step 100) ego.add(t, kmh) }

        fun step(vararg o: Tracked): FcwResult {
            ego.add(now, kmh)
            return logic.update(o.toList(), ego, now).also { now += 100 }
        }
        /** Repete por [ms]; devolve o maior nível e os sons tocados. */
        fun hold(ms: Long, vararg o: Tracked): Pair<FcwLevel, List<FcwLevel>> {
            val r = List((ms / 100).toInt()) { step(*o) }
            return r.maxOf { it.level } to r.mapNotNull { it.sound }
        }
    }

    // ---------------------------------------------------------------- tempo até bater

    @Test fun levelsByTimeLeft() {
        assertEquals(FcwLevel.NONE, Sim(60f).hold(500, at(30f, 10f)).first)      // 3,0 s
        assertEquals(FcwLevel.INFO, Sim(60f).hold(500, at(20f, 10f)).first)      // 2,0 s
        assertEquals(FcwLevel.ATTENTION, Sim(60f).hold(500, at(12f, 10f)).first) // 1,2 s
        assertEquals(FcwLevel.CRITICAL, Sim(60f).hold(500, at(7f, 10f)).first)   // 0,7 s
    }

    @Test fun imageDelayIsDiscounted() {
        // a imagem tem 1 s: a 25 m chegando a 10 m/s, na verdade faltam 15 m (1,5 s), não 25 (2,5 s)
        val r = Sim(60f, delay = 1f).run { step(at(24f, 10f)); step(at(24f, 10f)) }
        assertEquals(FcwLevel.ATTENTION, r.level)
        assertEquals(1.4f, r.target!!.leftS!!, 0.01f)
        assertEquals(FcwLevel.INFO, Sim(60f, delay = 0f).hold(300, at(24f, 10f)).first)
    }

    @Test fun brakingSinceTheImageCounts() {
        // na imagem (de 1 s atrás) o carro parado chegava a 10 m/s, a sua velocidade; de lá para cá você
        // freou de 36 para 21 km/h: faltam (15 − 7,9) m a 5,8 m/s = 1,2 s, e não (15 − 10) m a 10 m/s = 0,5 s
        fun after(braking: Boolean): FcwLevel {
            val s = Sim(36f, delay = 1f)
            for (i in 1..9) { if (braking) s.kmh = 36f - i * 15f / 9f; s.ego.add(s.now, s.kmh); s.now += 100 }
            return s.hold(200, at(15f, 10f)).first
        }
        assertEquals(FcwLevel.CRITICAL, after(braking = false))
        assertEquals(FcwLevel.NONE, after(braking = true)) // e, já freando, o aviso do meio não incomoda
    }

    @Test fun sensitivityScalesTheTime() {
        val two = at(20f, 10f) // 2,0 s
        assertEquals(FcwLevel.ATTENTION, Sim(60f, sens = Sensitivity.HIGH).hold(300, two).first)
        assertEquals(FcwLevel.INFO, Sim(60f, sens = Sensitivity.MEDIUM).hold(300, two).first)
        assertEquals(FcwLevel.NONE, Sim(60f, sens = Sensitivity.LOW).hold(300, two).first)
    }

    @Test fun doubtfulApproachWarnsLater() {
        assertEquals(FcwLevel.INFO, Sim(60f).hold(300, at(24f, 10f)).first)
        assertEquals(FcwLevel.NONE, Sim(60f).hold(300, at(24f, 10f, err = 3f)).first)
    }

    @Test fun impossibleApproachIsAWrongMeasure() {
        // a 36 km/h (10 m/s) nada que esteja no seu caminho chega a 20 m/s: é a outra mão ou um engano
        assertEquals(FcwLevel.NONE, Sim(36f).hold(500, at(12f, 20f)).first)
        // um pouco acima é tremor da caixa: vale a sua velocidade (11 m/s, não 14)
        val r = Sim(36f).run { step(at(12f, 14f)); step(at(12f, 14f)) }
        assertEquals(12f / 11f, r.target!!.leftS!!, 0.01f)
    }

    @Test fun carKeepingItsDistanceIsQuiet() {
        // a 62 km/h, 20 m atrás: 1,2 s. Antes o app apitava só por estar a menos de 30 m
        assertEquals(FcwLevel.NONE to emptyList<FcwLevel>(), Sim(62f).hold(10_000, at(20f, 0f)))
        assertEquals(FcwLevel.NONE, Sim(62f).hold(1000, at(20f, null)).first)
    }

    // ---------------------------------------------------------------- quem conta

    @Test fun whoIsNotInTheWayIsIgnored() {
        val s = Sim(60f)
        val r = s.hold(
            1000,
            at(7f, 10f, x = 3.5f),              // faixa do lado
            at(7f, 10f, passes = 3f),           // curva: vai passar ao lado
            at(7f, 30f, oncoming = true),       // vem na outra mão
            at(7f, 10f, kind = Kind.BICYCLE),   // no canto da rua
            at(7f, 10f, current = false),       // não foi mais visto
        )
        assertEquals(FcwLevel.NONE, r.first)
        assertEquals(FcwLevel.CRITICAL, s.hold(300, at(7f, 10f, passes = 0.5f)).first)
    }

    @Test fun standingPersonCountsAtOnce() {
        // pessoa confirmada, ainda sem medida de aproximação: conta como parada na rua
        assertEquals(FcwLevel.CRITICAL, Sim(36f).hold(300, at(7f, null, Kind.PERSON)).first)
        assertEquals(FcwLevel.NONE, Sim(36f).hold(300, at(7f, null, Kind.PERSON, confirmed = false)).first)
        assertEquals(FcwLevel.NONE, Sim(36f).hold(300, at(7f, null, Kind.CAR)).first)
    }

    @Test fun silentBelow20KmhOrWithoutSpeed() {
        assertEquals(FcwLevel.NONE, Sim(15f).hold(1000, at(3f, 4f)).first)
        assertEquals(FcwLevel.NONE, Sim(null).hold(1000, at(3f, 4f)).first)
        assertEquals(FcwLevel.CRITICAL, Sim(25f).hold(1000, at(3f, 6f)).first)
    }

    // ---------------------------------------------------------------- perto demais

    @Test fun tailgatingWarnsAfterAWhile() {
        val s = Sim(72f) // 20 m/s
        assertEquals(FcwLevel.NONE, s.hold(1800, at(15f, 0f)).first) // 0,75 s: alguém entrou na sua frente, pode abrir
        val (lv, sounds) = s.hold(2000, at(15f, 0f))
        assertEquals(FcwLevel.INFO, lv)
        assertEquals(listOf(FcwLevel.INFO), sounds)
        assertTrue(s.step(at(15f, 0f)).tooClose)
        assertEquals(0.75f, s.step(at(15f, 0f)).target!!.gapS, 0.01f)
    }

    @Test fun veryCloseIsAttention() {
        assertEquals(FcwLevel.ATTENTION, Sim(72f).hold(1500, at(8f, 0f)).first) // 0,4 s
    }

    @Test fun tailgatingDoesNotKeepBeeping() {
        val s = Sim(72f)
        val sounds = ArrayList<FcwLevel>()
        repeat(4) { // gruda e abre, gruda e abre
            sounds += s.hold(3000, at(15f, 0f)).second
            sounds += s.hold(1500, at(40f, 0f)).second
        }
        assertEquals(1, sounds.size)
    }

    @Test fun cityTrafficIsNotTailgating() {
        // a 30 km/h, 6 m atrás do carro: normal em fila
        assertEquals(FcwLevel.NONE, Sim(30f).hold(5000, at(6f, 0f)).first)
    }

    // ---------------------------------------------------------------- já freando

    @Test fun whileBrakingOnlyTheStrongestCounts() {
        val s = Sim(60f)
        fun brake(ms: Int, vararg o: Tracked) = List(ms / 100) { s.kmh = s.kmh!! - 0.9f; s.step(*o) } // 2,5 m/s²
        brake(2500)
        assertEquals(FcwLevel.NONE, brake(600, at(12f, 10f)).maxOf { it.level })
        assertEquals(FcwLevel.CRITICAL, brake(600, at(5f, 10f)).maxOf { it.level })
    }

    // ---------------------------------------------------------------- subir, descer e sons

    @Test fun risesWithTwoFramesInARow() {
        val s = Sim(60f)
        val r1 = s.step(at(12f, 10f))
        assertEquals(FcwLevel.NONE, r1.level); assertNull(r1.sound)
        val r2 = s.step(at(12f, 10f))
        assertEquals(FcwLevel.ATTENTION, r2.level); assertEquals(FcwLevel.ATTENTION, r2.sound)
        assertNull(s.step(at(12f, 10f)).sound) // no mesmo nível não toca de novo
        assertFalse(r2.tooClose)
    }

    @Test fun oneBadFrameDoesNothing() {
        val s = Sim(60f)
        repeat(5) {
            assertEquals(FcwLevel.NONE, s.step(at(7f, 10f)).level)
            assertEquals(FcwLevel.NONE, s.step().level)
        }
    }

    @Test fun staysOnForAMoment() {
        val s = Sim(60f)
        s.hold(200, at(12f, 10f))
        repeat(8) { assertEquals(FcwLevel.ATTENTION, s.step().level) }
        s.step()
        assertEquals(FcwLevel.NONE, s.step().level)
    }

    @Test fun sameLevelWaitsToSoundAgain() {
        val s = Sim(60f)
        assertEquals(listOf(FcwLevel.INFO), s.hold(300, at(20f, 10f)).second)
        s.hold(1000)
        assertEquals(FcwLevel.INFO to emptyList<FcwLevel>(), s.hold(300, at(20f, 10f))) // 1,3 s depois: só na tela
        s.hold(2500)
        assertEquals(listOf(FcwLevel.INFO), s.hold(300, at(20f, 10f)).second)
    }

    @Test fun worseSoundsAtOnce() {
        val s = Sim(60f)
        assertEquals(listOf(FcwLevel.INFO), s.hold(300, at(20f, 10f)).second)
        assertEquals(listOf(FcwLevel.CRITICAL), s.hold(300, at(7f, 10f)).second)
    }
}
