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
        assertNull(map.nextTurn(c))
    }

    @Test fun turnAheadIsRightAndWhere() {
        // rua de (0, -100) a (0, 100) e depois para nordeste (45°): curva à direita a ~100 m
        val m = OsmMap.parse("""{"elements":[
            ${way(1, "\"highway\":\"residential\"", Triple(1, 0.0, -100.0), Triple(2, 0.0, 0.0), Triple(3, 0.0, 100.0))},
            ${way(2, "\"highway\":\"residential\"", Triple(3, 0.0, 100.0), Triple(4, 100.0, 200.0))}
        ]}""", 0.0, 0.0)
        val c = m.corridor(m.match(0f, 0f, 0f)!!)
        val t = m.nextTurn(c)!!
        assertTrue(t.right)
        assertTrue("curva a ${t.dist} m", t.dist in 100f..110f)
        assertEquals(45f, t.deg, 3f)
    }

    @Test fun pointsAheadInOrder() {
        // faixa de pedestre a 50 m e lombada a 70 m, ambas em cima da rua; nada atrás
        val c = map.corridor(map.match(0f, 0f, 0f)!!)
        val ahead = map.nextPoints(c)
        assertEquals(OsmMap.PointKind.CROSSING, ahead[0].kind)
        assertEquals(50f, ahead[0].dist, 0.5f)
        assertEquals(OsmMap.PointKind.BUMP, ahead[1].kind)
        assertEquals(70f, ahead[1].dist, 0.5f)
        val desc = map.describeAhead(c)!!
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
        val desc = m.describeAhead(c)!!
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

    @Test fun findsTheStreetToTurnInto() {
        // rua principal para o norte; a 100 m sai uma para a direita, a 130 m uma de mão única que
        // CHEGA na principal pela direita (contramão para quem vira) e a 160 m uma para a esquerda
        val m = OsmMap.parse("""{"elements":[
            ${way(1, "\"highway\":\"residential\"", Triple(1, 0.0, -100.0), Triple(2, 0.0, 100.0), Triple(3, 0.0, 130.0), Triple(4, 0.0, 160.0), Triple(5, 0.0, 300.0))},
            ${way(2, "\"highway\":\"residential\"", Triple(2, 0.0, 100.0), Triple(6, 80.0, 100.0))},
            ${way(3, "\"highway\":\"residential\",\"oneway\":\"yes\"", Triple(7, 80.0, 130.0), Triple(3, 0.0, 130.0))},
            ${way(4, "\"highway\":\"residential\"", Triple(4, 0.0, 160.0), Triple(8, -80.0, 160.0))}
        ]}""", 0.0, 0.0)
        val c = m.corridor(m.match(0f, 0f, 0f)!!)
        val right = (PI / 2).toFloat()
        // o app de navegação diz 115 m: a esquina de verdade está a 100 m
        val r = m.turnStreet(c, 115f, right)!!
        assertEquals(100f, r.s, 1f)
        assertEquals(right, r.angle, 0.05f)
        // a 128 m a rua mais perto é contramão: continua valendo a de 100 m
        assertEquals(100f, m.turnStreet(c, 128f, right)!!.s, 1f)
        // para a esquerda só há a de 160 m
        assertEquals(160f, m.turnStreet(c, 150f, -right)!!.s, 1f)
        assertNull("nada à esquerda perto de 60 m", m.turnStreet(c, 60f, -right))
        assertNull("saída leve não é uma esquina de 90°", m.turnStreet(c, 100f, 0.35f))
    }

    @Test fun ownCurveIsNotATurn() {
        // a própria rua faz a curva de 90° à direita: não há esquina onde virar
        val m = OsmMap.parse("""{"elements":[
            ${way(1, "\"highway\":\"residential\"", Triple(1, 0.0, -100.0), Triple(2, 0.0, 40.0), Triple(3, 10.0, 60.0), Triple(4, 30.0, 70.0), Triple(5, 300.0, 70.0))}
        ]}""", 0.0, 0.0)
        val c = m.corridor(m.match(0f, 0f, 0f)!!)
        for (d in listOf(30f, 48f, 62f, 85f)) assertNull("a $d m", m.turnStreet(c, d, (PI / 2).toFloat()))
    }
}
