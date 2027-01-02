package com.dashlive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class OsmMapTest {

    // mapa de mentira em volta de (0, 0): 1 grau de latitude = 110 540 m; no equador 1 de longitude = 111 320 m
    private fun lat(y: Double) = y / OsmMap.M_PER_DEG_LAT
    private fun lon(x: Double) = x / OsmMap.M_PER_DEG_LON

    private fun way(id: Long, tags: String, vararg pts: Triple<Long, Double, Double>): String {
        val nodes = pts.joinToString(",") { it.first.toString() }
        val geom = pts.joinToString(",") { """{"lat":${lat(it.third)},"lon":${lon(it.second)}}""" }
        return """{"type":"way","id":$id,"nodes":[$nodes],"geometry":[$geom],"tags":{$tags}}"""
    }

    private val json = """{"elements":[
        ${way(1, "\"highway\":\"residential\",\"lanes\":\"2\"", Triple(1, 0.0, -100.0), Triple(2, 0.0, 0.0), Triple(3, 0.0, 100.0))},
        ${way(2, "\"highway\":\"residential\"", Triple(3, 0.0, 100.0), Triple(4, 10.0, 200.0))},
        ${way(3, "\"highway\":\"residential\"", Triple(3, 0.0, 100.0), Triple(5, 100.0, 100.0))},
        ${way(4, "\"highway\":\"primary\",\"oneway\":\"yes\",\"lanes\":\"3\",\"bridge\":\"yes\",\"lit\":\"yes\"", Triple(6, 200.0, 0.0), Triple(7, 200.0, 100.0))},
        ${way(5, "\"highway\":\"footway\"", Triple(8, -50.0, 0.0), Triple(9, -50.0, 100.0))},
        {"type":"node","id":10,"lat":${lat(50.0)},"lon":${lon(0.0)},"tags":{"highway":"crossing"}},
        {"type":"node","id":11,"lat":${lat(70.0)},"lon":${lon(0.0)},"tags":{"traffic_calming":"bump"}}
    ]}"""

    private val map = OsmMap.parse(json, 0.0, 0.0)

    @Test fun parsesWaysAndPoints() {
        assertEquals(5, map.ways.size)
        assertEquals(2, map.points.size)
        assertEquals(OsmMap.PointKind.CROSSING, map.points[0].kind)
        assertEquals(OsmMap.PointKind.BUMP, map.points[1].kind)
        val w = map.ways[0]
        assertEquals(100f, w.y(2), 0.5f)
        val p = map.ways[3]
        assertEquals(1, p.oneway)
        assertEquals(3, p.lanes)
        assertTrue(p.bridge && p.lit)
        assertFalse(map.ways[4].drivable)
    }

    @Test fun matchesDirection() {
        val north = map.match(2f, 10f, 0f)!!
        assertEquals(1L, north.way.id)
        assertFalse(north.reverse)
        assertEquals(2f, north.dist, 0.1f)
        val south = map.match(2f, 10f, PI.toFloat())!!
        assertTrue(south.reverse)
    }

    @Test fun neverMatchesAgainstOneway() {
        // perto só da rua de mão única (x = 200), andando para o sul: não pode encaixar nela
        assertNull(map.match(201f, 50f, PI.toFloat()))
        assertNotNull(map.match(201f, 50f, 0f))
    }

    @Test fun corridorFollowsStraightestRoad() {
        val m = map.match(0f, 10f, 0f)!!
        val c = map.corridor(m, ahead = 150f, behind = 30f)
        assertTrue("começa atrás do carro", c.start < -20f)
        assertTrue("vai pelo menos 150 m", c.end >= 150f)
        // no nó (0, 100) segue para (10, 200) (quase reto), não para a rua lateral (100, 100)
        assertEquals(10f, c.xy[c.count * 2 - 2], 0.5f)
        assertEquals(200f, c.xy[c.count * 2 - 1], 0.5f)
        // a faixa de pedestre (0, 50) fica a 40 m à frente do carro, em cima do trecho
        val (s, d) = c.project(0f, 50f)
        assertEquals(40f, s, 0.5f)
        assertEquals(0f, d, 0.1f)
        assertEquals(1, c.lanesAhead(c.segAt(0f)))
        assertEquals(1, c.lanesBack(c.segAt(0f)))
    }

    @Test fun pointOnCorridor() {
        val c = map.corridor(map.match(0f, 0f, 0f)!!)
        val o = FloatArray(3)
        c.at(50f, o)
        assertEquals(0f, o[0], 0.1f)
        assertEquals(50f, o[1], 0.1f)
        assertEquals(0f, o[2], 0.01f) // rumo norte
    }

    @Test fun straightRoadHasNoTurnAhead() {
        // a rua do mapa de mentira segue quase reta (5,7° no último trecho): nenhuma curva de 30°
        val c = map.corridor(map.match(0f, 0f, 0f)!!)
        assertTrue(map.turns(c).isEmpty())
    }

    @Test fun turnAheadIsRightAndWhere() {
        // rua de (0, -100) a (0, 100) e depois para nordeste (45°): curva à direita a ~100 m
        val m = OsmMap.parse("""{"elements":[
            ${way(1, "\"highway\":\"residential\"", Triple(1, 0.0, -100.0), Triple(2, 0.0, 0.0), Triple(3, 0.0, 100.0))},
            ${way(2, "\"highway\":\"residential\"", Triple(3, 0.0, 100.0), Triple(4, 100.0, 200.0))}
        ]}""", 0.0, 0.0)
        val c = m.corridor(m.match(0f, 0f, 0f)!!)
        val t = m.turns(c).single()
        assertTrue(t.right)
        assertTrue("curva a ${t.dist} m", t.dist in 75f..100f)
        assertEquals(45f, t.deg, 3f)
        assertTrue("esquina: raio de ${t.radiusM} m", t.radiusM in 20f..45f)
    }

    /** Curva de verdade, desenhada no mapa com um ponto a cada [step] m: começa onde a reta acaba e tem o raio certo. */
    private fun curve(radius: Double, step: Double): OsmMap.Turn {
        val nodes = ArrayList<Triple<Long, Double, Double>>()
        nodes += Triple(1L, 0.0, -100.0)
        val n = (radius * Math.PI / 2 / step).toInt().coerceAtLeast(2)
        for (i in 0..n) { // reta até y = 80 e um quarto de volta para a direita
            val a = Math.PI / 2 * i / n
            nodes += Triple(2L + i, radius * (1 - Math.cos(a)), 80 + radius * Math.sin(a))
        }
        nodes += Triple(3L + n, radius + 300.0, 80 + radius)
        val m = OsmMap.parse("""{"elements":[${way(1, "\"highway\":\"primary\"", *nodes.toTypedArray())}]}""", 0.0, 0.0)
        return m.turns(m.corridor(m.match(0f, 0f, 0f)!!, ahead = 400f)).single()
    }

    @Test fun raioDaCurvaNaoDependeDeComoOMapaFoiDesenhado() {
        for ((radius, step) in listOf(40.0 to 5.0, 40.0 to 12.0, 90.0 to 10.0, 90.0 to 25.0, 150.0 to 20.0, 150.0 to 40.0)) {
            val t = curve(radius, step)
            val name = "raio $radius, um ponto a cada $step m"
            assertTrue("$name: começa a ${t.dist} m", t.dist in 50f..90f)
            assertTrue("$name: deu ${t.radiusM} m", t.radiusM in (radius * 0.85).toFloat()..(radius * 1.15).toFloat())
            assertTrue("$name: virou ${t.deg}°", t.deg in 80f..95f)
        }
    }

    /** Curva em "S": larga para a esquerda e logo depois fechada para a direita. São duas curvas. */
    @Test fun curvaEmSSaoDuas() {
        val nodes = ArrayList<Triple<Long, Double, Double>>()
        var x = 0.0; var y = -100.0; var h = 0.0; var id = 1L
        nodes += Triple(id++, x, y)
        fun go(meters: Double, degrees: Double) { // anda em pedaços de 10 m virando aos poucos
            val n = (meters / 10).toInt()
            repeat(n) { h += Math.toRadians(degrees / n); x += 10 * Math.sin(h); y += 10 * Math.cos(h); nodes += Triple(id++, x, y) }
        }
        go(150.0, 0.0); go(120.0, -40.0); go(70.0, 80.0); go(100.0, 0.0)
        val m = OsmMap.parse("""{"elements":[${way(1, "\"highway\":\"tertiary\"", *nodes.toTypedArray())}]}""", 0.0, 0.0)
        val t = m.turns(m.corridor(m.match(0f, 0f, 0f)!!, ahead = 400f))
        assertEquals(listOf(false, true), t.map { it.right })
        assertEquals(172f, t[0].radiusM, 25f)
        assertEquals(50f, t[1].radiusM, 8f)
        assertEquals("onde a segunda começa", 170f, t[1].dist, 15f)
    }

    @Test fun pointsAheadInOrder() {
        // faixa de pedestre a 50 m e lombada a 70 m, ambas em cima da rua; nada atrás
        val c = map.corridor(map.match(0f, 0f, 0f)!!)
        val ahead = map.nextPoints(c)
        assertEquals(OsmMap.PointKind.CROSSING, ahead[0].kind)
        assertEquals(50f, ahead[0].dist, 0.5f)
        assertEquals(OsmMap.PointKind.BUMP, ahead[1].kind)
        assertEquals(70f, ahead[1].dist, 0.5f)
        val desc = OsmMap.describe(null, ahead)!!
        assertTrue(desc, desc.contains("lombada em 70 m"))
    }

    @Test fun radarIsAPoint() {
        val m = OsmMap.parse("""{"elements":[{"type":"node","id":20,"lat":${lat(30.0)},"lon":${lon(0.0)},"tags":{"highway":"speed_camera"}}]}""", 0.0, 0.0)
        assertEquals(1, m.points.size)
        assertEquals(OsmMap.PointKind.RADAR, m.points[0].kind)
    }

    @Test fun countsRadarsAhead() {
        // dois radares na própria rua, a 120 m e a 200 m à frente do carro
        val m = OsmMap.parse("""{"elements":[
            ${way(1, "\"highway\":\"residential\"", Triple(1, 0.0, -100.0), Triple(2, 0.0, 0.0), Triple(3, 0.0, 300.0))},
            {"type":"node","id":30,"lat":${lat(120.0)},"lon":${lon(0.0)},"tags":{"highway":"speed_camera"}},
            {"type":"node","id":31,"lat":${lat(200.0)},"lon":${lon(0.0)},"tags":{"highway":"speed_camera"}}
        ]}""", 0.0, 0.0)
        val c = m.corridor(m.match(0f, 0f, 0f)!!)
        val desc = OsmMap.describe(null, m.nextPoints(c))!!
        assertTrue(desc, desc.contains("2 radares, o próximo em 120 m"))
    }

    @Test fun parsesBuildingsWithHeight() {
        // prédio de 3 andares (3 × 3 m + 1 m) com contorno fechado; não é rua
        val m = OsmMap.parse("""{"elements":[
            ${way(40, "\"building\":\"yes\",\"building:levels\":\"3\"", Triple(41, 0.0, 0.0), Triple(42, 10.0, 0.0), Triple(43, 10.0, 10.0), Triple(44, 0.0, 0.0))}
        ]}""", 0.0, 0.0)
        assertEquals(0, m.ways.size)
        assertEquals(1, m.buildings.size)
        assertEquals(10f, m.buildings[0].height, 0.01f)
        assertEquals(4, m.buildings[0].xy.size / 2)
    }

    @Test fun parsesTreesAndWalls() {
        val m = OsmMap.parse("""{"elements":[
            {"type":"node","id":50,"lat":${lat(5.0)},"lon":${lon(3.0)},"tags":{"natural":"tree"}},
            ${way(51, "\"barrier\":\"wall\"", Triple(52, 0.0, 0.0), Triple(53, 20.0, 0.0))},
            ${way(54, "\"barrier\":\"fence\",\"height\":\"1.5 m\"", Triple(55, 0.0, 5.0), Triple(56, 20.0, 5.0))}
        ]}""", 0.0, 0.0)
        assertEquals(1, m.trees.size)
        assertEquals(3f, m.trees[0][0], 0.01f)
        assertEquals(2, m.walls.size)
        assertEquals(2f, m.walls[0].height, 0.01f)
        assertEquals(1.5f, m.walls[1].height, 0.01f)
        assertEquals(0, m.points.size)
    }
}
