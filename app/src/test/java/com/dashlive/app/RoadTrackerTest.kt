package com.dashlive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class RoadTrackerTest {
    private val step = 80L

    /** Roda [seconds] s de trânsito; [scene] diz o que o detector vê em cada passada (t em s, onde olhou). */
    private fun run(
        seconds: Float, kmh: Float? = 60f, night: Boolean = false, tracker: RoadTracker = RoadTracker(), traffic: Traffic = Traffic(),
        from: Long = 0, each: (List<Tracked>, Float) -> Unit = { _, _ -> }, scene: Traffic.(Float, Look) -> List<Seen>,
    ): List<Tracked> {
        var out = emptyList<Tracked>()
        for (i in 0..(seconds * 1000 / step).toInt()) {
            val t = i * step / 1000f
            val look = tracker.next(kmh)
            val r = tracker.region(look)
            // o recorte só vê o que está dentro dele
            val seen = traffic.scene(t, look).filter { it.l >= r.l && it.r <= r.r && it.t >= r.t && it.b <= r.b }
            out = tracker.update(seen, look, traffic.lens, from + i * step, kmh?.div(3.6f), night)
            each(out, t)
        }
        return out
    }

    // ---------------------------------------------------------------- lente e distância

    @Test fun lensOfTheA200() {
        assertEquals(282.07f, Lens.defaultFocal(640), 0.05f) // 130°: 320 px ÷ 65° em radianos
        val lens = Lens(640, 360)
        assertEquals(15f, lens.distance(1.5f, 1.5f * lens.focalPx / 15f / 360f), 0.01f)
        assertEquals(3.5f, lens.lateral(0.5f + kotlin.math.atan(3.5f / 20f) * lens.focalPx / 640f, 20f), 0.02f)
        assertEquals(500f, Lens(640, 360, 500f).focalPx, 0f) // calibrada pelo usuário
    }

    @Test fun measuresDistanceAndSide() {
        val o = run(2f) { _, _ -> listOf(see(Kind.CAR, 15f), see(Kind.CAR, 12f, x = 3.5f)) }.sortedBy { it.lateralM }
        assertEquals(2, o.size)
        assertEquals(15f, o[0].distanceM, 0.3f); assertEquals(0f, o[0].lateralM, 0.1f)
        assertEquals(12f, o[1].distanceM, 0.3f); assertEquals(3.5f, o[1].lateralM, 0.15f)
    }

    @Test fun pickupCalledTruckGetsACarDistance() {
        // picape (1,8 m) que o detector chama de caminhão: com 3 m de altura ela "ficaria" a 25 m, não a 15
        val pickup = run(4f) { _, _ -> listOf(see(Kind.TRUCK, 15f, h = 1.8f)) }.single()
        assertEquals(15f, pickup.distanceM, 1.5f)
        assertEquals(Kind.CAR, pickup.kind) // e é desenhada como carro
        val box = run(4f) { _, _ -> listOf(see(Kind.TRUCK, 15f, w = 2.5f, h = 3.3f)) }.single()
        assertEquals(15f, box.distanceM, 1.5f)
        assertEquals(Kind.TRUCK, box.kind)
    }

    @Test fun tallCarIsNotCloserThanItIs() {
        // furgão (2,2 m) que o detector chama de carro: com 1,5 m de altura pareceria estar a 8 m, e dentro da sua faixa
        val van = run(4f) { _, _ -> listOf(see(Kind.CAR, 12f, x = 2.6f, h = 2.2f)) }.single()
        assertEquals(12f, van.distanceM, 1.2f)
        assertEquals(2.6f, van.lateralM, 0.3f)
    }

    @Test fun learnsTheHorizonOfThisMount() {
        val tracker = RoadTracker()
        run(60f, tracker = tracker, traffic = Traffic(horizon = 0.50f)) { _, _ -> listOf(see(Kind.CAR, 12f), see(Kind.CAR, 15f, x = 3.5f)) }
        assertEquals(0.50f, tracker.horizon, 0.02f)
    }

    // ---------------------------------------------------------------- aproximação

    @Test fun measuresHowFastItComesInSpiteOfTheJitter() {
        // de 40 a 24 m, a 8 m/s, só no zoom, com a caixa tremendo como no vídeo de verdade
        val errors = ArrayList<Float>()
        for (seed in 1..20) run(2f, traffic = Traffic(seed, noisePx = 0.35f), each = { o, t ->
            if (t > 1.2f) o.single().closingMs?.let { errors += it - 8f }
        }) { t, look -> if (look == Look.FULL) emptyList() else listOf(see(Kind.CAR, 40f - 8f * t)) }
        assertEquals(0f, errors.average().toFloat(), 0.6f)
        assertTrue("erro médio ${errors.map { abs(it) }.average()}", errors.map { abs(it) }.average() < 1.6)
    }

    @Test fun steadyCarIsNotApproaching() {
        val o = run(2f) { _, _ -> listOf(see(Kind.CAR, 18f)) }.single()
        assertEquals(0f, o.closingMs!!, 0.2f)
    }

    @Test fun knowsWhoWillPassBeside() {
        // parado na outra faixa da curva: está na sua frente agora, mas vai passar a 3,5 m
        val beside = run(1.2f) { t, _ -> listOf(see(Kind.CAR, 30f - 12f * t, x = 3.5f * (t / 2.5f))) }.single()
        assertTrue("passa a ${beside.passesAtM}", abs(beside.passesAtM!!) > 2f)
        val ahead = run(1.2f) { t, _ -> listOf(see(Kind.CAR, 30f - 12f * t)) }.single()
        assertEquals(0f, ahead.passesAtM!!, 0.3f)
    }

    // ---------------------------------------------------------------- vem de frente

    @Test fun oncomingIsWhoComesFasterThanYouDrive() {
        // você a 50 km/h (13,9 m/s); o outro também: chega a 28 m/s
        val seen = ArrayList<Boolean>()
        run(1.4f, kmh = 50f, each = { o, _ -> o.firstOrNull()?.let { seen += it.oncoming } }) { t, _ -> listOf(see(Kind.CAR, 50f - 27.8f * t, x = -3.3f)) }
        assertTrue(seen.last())
        // parado no caminho: chega na sua velocidade, não é "de frente"
        val parked = run(1.4f, kmh = 50f) { t, _ -> listOf(see(Kind.CAR, 40f - 13.9f * t)) }.single()
        assertFalse(parked.oncoming)
    }

    @Test fun lightsOnlyCountAtNight() {
        // de dia, lataria clara e reflexo passam por farol: metade dos carros à frente era descartada
        val bright: Traffic.(Float, Look) -> List<Seen> = { _, _ -> listOf(see(Kind.CAR, 15f).apply { oncoming = true }) }
        assertFalse(run(1f, night = false, scene = bright).single().oncoming)
        assertTrue(run(1f, night = true, scene = bright).single().oncoming)
    }

    // ---------------------------------------------------------------- quadro inteiro e zoom

    @Test fun alternatesWholeFrameAndZoomBySpeed() {
        val t = RoadTracker()
        fun four(kmh: Float?) = List(4) { t.next(kmh) }.toSet()
        assertEquals(setOf(Look.FULL, Look.CENTER), four(15f))
        assertEquals(setOf(Look.FULL, Look.CENTER), four(null))
        assertEquals(setOf(Look.FULL, Look.FAR), four(60f))
        assertEquals(setOf(Look.FULL, Look.FAR), four(28f)) // só volta ao zoom menor abaixo de 25
        assertEquals(setOf(Look.FULL, Look.CENTER), four(20f))
    }

    @Test fun farCarSeenOnlyInTheZoomStays() {
        // a 40 m o quadro inteiro não vê o carro: isso não pode apagá-lo nem fazê-lo piscar
        val flicker = ArrayList<Boolean>()
        val o = run(3f, each = { l, t -> if (t > 1f) flicker += l.size == 1 && l[0].current }) { _, look ->
            if (look == Look.FULL) emptyList() else listOf(see(Kind.CAR, 40f))
        }
        assertEquals(40f, o.single().distanceM, 1f)
        assertTrue(flicker.all { it })
    }

    @Test fun nearPedestrianAtTheSideStays() {
        // ao lado, o zoom não o vê; só o quadro inteiro
        val o = run(3f) { _, _ -> listOf(see(Kind.PERSON, 7f, x = 4f, w = 0.6f)) }.single()
        assertEquals(7f, o.distanceM, 0.3f)
        assertTrue(o.current)
    }

    @Test fun oncomingCarDoesNotBecomeTheOneAhead() {
        // o da frente fica a 31 m (só o zoom o vê); outro vem na outra mão, de 45 a 4 m, e passa. Se o rastreador
        // confundisse os dois, o da frente pareceria chegar a 100 km/h
        val ids = HashSet<Int>()
        run(1.5f, kmh = 50f, traffic = Traffic(5, noisePx = 0.35f), each = { o, _ ->
            val lead = o.filter { abs(it.lateralM) < 1.5f }
            ids += lead.map { it.id }
            for (l in lead) assertTrue("chega a ${l.closingMs}", (l.closingMs ?: 0f) < 6f)
        }) { t, look ->
            listOfNotNull(
                if (look == Look.FULL) null else see(Kind.CAR, 31f),
                see(Kind.CAR, 45f - 27f * t, x = -3.6f).takeIf { 45f - 27f * t < (if (look == Look.FULL) 22f else 45f) },
            )
        }
        assertEquals(1, ids.size)
    }

    @Test fun whoIsHiddenForAMomentKeepsComing() {
        // sumiu por um quadro: a distância continua diminuindo e ele fica na faixa dele
        val tracker = RoadTracker()
        val a = run(1f, tracker = tracker) { t, _ -> listOf(see(Kind.CAR, 20f - 10f * t, x = 3.5f)) }.single()
        val tr = Traffic()
        val b = tracker.update(emptyList(), Look.FULL, tr.lens, 1040, 15f, false).single()
        assertTrue(b.distanceM < a.distanceM)
        assertEquals(a.lateralM, b.lateralM, 0.01f)
    }

    @Test fun whoDisappearsIsForgotten() {
        val tracker = RoadTracker()
        run(1f, tracker = tracker) { _, _ -> listOf(see(Kind.CAR, 15f)) }
        val after = run(0.25f, tracker = tracker, from = 1080) { _, _ -> emptyList() }.single()
        assertFalse(after.current) // ainda guardado, mas os avisos não o usam mais
        assertEquals(0, run(1f, tracker = tracker, from = 1400) { _, _ -> emptyList() }.size)
    }

    @Test fun sameCarKeepsItsNumber() {
        val ids = HashSet<Int>()
        // dois carros lado a lado, o detector trocando carro por caminhão de vez em quando
        run(3f, traffic = Traffic(3, noisePx = 0.8f), each = { o, _ -> ids += o.map { it.id } }) { t, _ ->
            val odd = (t * 12).toInt() % 5 == 0
            listOf(see(if (odd) Kind.TRUCK else Kind.CAR, 14f, h = 1.5f), see(Kind.CAR, 14f, x = 3.5f))
        }
        assertEquals(2, ids.size)
    }

    @Test fun twoBoxesOnTheSameVehicleAreOne() {
        val o = run(1f) { _, _ -> listOf(see(Kind.CAR, 15f, score = 0.8f), see(Kind.TRUCK, 15f, h = 1.6f, score = 0.5f)) }
        assertEquals(Kind.CAR, o.single().kind)
    }

    @Test fun smallBoxWarnsButIsNotDrawn() {
        val o = run(1f) { _, _ -> listOf(see(Kind.CAR, 30f).apply { small = true }) }.single()
        assertTrue(o.confirmed)
        assertFalse(o.shown)
    }

    @Test fun speedUnknownUntilSeenEnough() {
        val tracker = RoadTracker(); val tr = Traffic()
        val first = tracker.update(listOf(tr.see(Kind.CAR, 15f)), Look.FULL, tr.lens, 0, 15f, false).single()
        assertNull(first.closingMs)
        assertFalse(first.confirmed)
        assertNotNull(run(0.6f, tracker = tracker, from = 80) { _, _ -> listOf(see(Kind.CAR, 15f)) }.single().closingMs)
    }
}
