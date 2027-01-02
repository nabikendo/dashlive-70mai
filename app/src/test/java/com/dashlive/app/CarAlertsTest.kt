package com.dashlive.app

import com.dashlive.app.Notice.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarAlertsTest {
    private val a = CarAlerts()
    private var now = 0L

    /** [seconds] s com os mesmos valores, como o app recebe (2 por segundo); devolve os avisos. */
    private fun drive(seconds: Int, d: ObdManager.Data): List<Notice> =
        (0 until seconds * 2).flatMap { now += 500; a.update(now, d).map { it.notice } }

    private fun engine(c: Int) = ObdManager.Data(rpm = 2000, coolant = c, volts = 14.1f, fuel = 50)
    private fun battery(v: Float, rpm: Int?) = ObdManager.Data(rpm = rpm, volts = v)

    @Test fun tudoNormalNaoAvisa() {
        for (c in listOf(40, 88, 98, 105, 109)) assertTrue("$c °C", drive(60, engine(c)).isEmpty())
        assertFalse(a.engineHot || a.batteryLow || a.fuelLow)
    }

    @Test fun semLeituraNaoAvisa() = assertTrue(drive(120, ObdManager.Data()).isEmpty())

    @Test fun motorQuenteAvisaUmaVezAteEsfriar() {
        assertEquals(listOf("Motor quente: 111 °C"), drive(120, engine(111)).map { it.title })
        assertTrue(a.engineHot)
        assertTrue("em volta do limite não repete", drive(60, engine(109)).isEmpty() && drive(60, engine(111)).isEmpty())
        drive(30, engine(98))
        assertFalse(a.engineHot)
        assertEquals("esfriou e esquentou de novo", 1, drive(60, engine(112)).size)
    }

    @Test fun motorMuitoQuenteRepeteACadaMinuto() {
        val n = drive(185, engine(118))
        assertEquals(3, n.size)
        assertTrue("só o aviso grave, não os dois", n.all { it.title == "Motor muito quente: 118 °C" && it.urgent })
        assertTrue("esfriando, o aviso leve não aparece", drive(60, engine(112)).isEmpty())
    }

    @Test fun umaLeituraErradaNaoAvisa() {
        drive(30, engine(92))
        assertTrue(drive(10, engine(130)).isEmpty())
        assertTrue(drive(60, engine(92)).isEmpty())
    }

    @Test fun partidaNaoEBateriaFraca() {
        assertTrue("12,3 V parado é normal", drive(60, battery(12.3f, 0)).isEmpty())
        assertTrue("a partida derruba por uma leitura", drive(10, battery(9.8f, 250)).isEmpty())
        assertTrue(drive(60, battery(14.2f, 900)).isEmpty())
    }

    @Test fun bateriaFracaComOMotorDesligado() {
        val n = drive(120, battery(11.5f, 0))
        assertEquals(listOf("Bateria fraca: 11,5 V"), n.map { it.title })
        assertEquals(Kind.BATTERY, n[0].kind)
        // ignição desligada: o adaptador ainda mede a tensão, mas o carro não diz a rotação
        assertEquals(1, CarAlerts().let { b -> (0 until 60).sumOf { b.update(it * 500L, battery(11.5f, null)).size } })
    }

    @Test fun alternadorParado() {
        assertTrue("carga inteligente pode baixar por uns segundos", drive(40, battery(12.1f, 2000)).isEmpty())
        drive(30, battery(14.0f, 2000))
        assertEquals(listOf("Bateria não está carregando"), drive(300, battery(12.1f, 2000)).map { it.title })
    }

    @Test fun tanqueBaixoAvisaUmaVez() {
        assertTrue(drive(120, ObdManager.Data(fuel = 15)).isEmpty())
        val n = ArrayList<Notice>()
        repeat(20) { n += drive(30, ObdManager.Data(fuel = 13)); n += drive(70, ObdManager.Data(fuel = 12)) } // balança
        assertEquals(listOf("Tanque baixo: 12%"), n.map { it.title })
        drive(60, ObdManager.Data(fuel = 80)) // abasteceu
        assertEquals(1, drive(120, ObdManager.Data(fuel = 9)).size)
    }
}
