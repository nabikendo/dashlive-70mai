package com.dashlive.app

import android.os.SystemClock
import android.view.View
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** O cartão "Carro" na tela de verdade, com as leituras do adaptador de mentira. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TABLET)
class CarPanelTest {
    private fun MainScreen.text(id: Int) = activity.findViewById<TextView>(id).text.toString()
    private val MainScreen.now get() = SystemClock.elapsedRealtime()

    @Test fun abreComOAdaptadorJaEscolhido() {
        val s = MainScreen(prefs = mapOf("obdAddr" to "00:11:22:33:44:55", "obdName" to "OBDII"))
        assertTrue(s.text(R.id.carStatus).isNotBlank())
        s.leave(); s.advance(500); s.comeBack()
        s.close()
    }

    @Test fun valoresLuzesEVelocidade() {
        val s = MainScreen()
        val car = s.activity.car
        car.onData(ObdManager.Data(speed = 47, rpm = 2100, coolant = 92, fuel = 40, volts = 14.1f, left = true, lights = true, bodyAt = s.now))
        assertEquals("47", s.text(R.id.carSpeed))
        assertEquals("2100", s.text(R.id.carRpm))
        assertEquals("92", s.text(R.id.carTemp))
        assertEquals("40", s.text(R.id.carFuel))
        // a mesma velocidade e as mesmas luzes na Estrada e nos avisos
        assertEquals(47f, s.road.speedKmh!!, 0f)
        assertEquals(47f, s.activity.road.speed()!!, 0f)
        assertTrue(s.road.turnLeft && !s.road.turnRight && s.road.lowBeam && !s.road.highBeam && s.road.lightsKnown)
        // enquanto o carro informa a velocidade, a do GPS não entra
        s.gps(-30.0, -20.0, 60f, 0f)
        assertEquals(47f, s.road.speedKmh!!, 0f)

        // farol alto: a mensagem dele chega à parte
        car.onData(ObdManager.Data(speed = 47, lights = true, bodyAt = s.now, highBeam = true, beamsAt = s.now))
        assertTrue(s.road.highBeam && !s.road.lowBeam && !s.road.turnLeft)

        // mensagem velha = apagado
        val old = s.now
        s.advance(12_000)
        car.onData(ObdManager.Data(left = true, lights = true, bodyAt = old, highBeam = true, beamsAt = old))
        assertFalse(s.road.turnLeft || s.road.lowBeam || s.road.highBeam || s.road.lightsKnown)
        // o carro parou de informar a velocidade: volta a valer a do GPS
        s.gps(-30.0, -20.0, 60f, 0f)
        assertEquals(60f, s.road.speedKmh!!, 0.1f)
        s.close()
    }

    private fun MainScreen.hot() = repeat(20) {
        activity.car.onData(ObdManager.Data(speed = 47, rpm = 2100, coolant = 117, fuel = 40, volts = 14.1f)); advance(1000)
    }

    @Test fun motorQuenteApareceGrandeNaEstrada() {
        val s = MainScreen()
        s.hot()
        assertEquals("Motor muito quente: 117 °C", s.notice?.title)
        assertEquals(s.activity.getColor(R.color.live), s.activity.findViewById<TextView>(R.id.carTemp).currentTextColor)
        s.advance(11_000)
        assertEquals("o aviso sai depois de 10 s", null, s.notice)
        s.close()
    }

    @Test fun motorQuenteNoVideoViraMensagem() {
        val s = MainScreen()
        s.activity.findViewById<View>(R.id.btnRoad).performClick(); s.advance(200)
        s.hot()
        assertEquals("Motor muito quente: 117 °C. Pare em lugar seguro e desligue", ShadowToast.getTextOfLatestToast())
        s.close()
    }

    @Test fun avisosDoCarroDesligados() {
        val s = MainScreen(prefs = mapOf("alert_car" to false))
        s.hot()
        assertEquals(null, s.notice)
        s.close()
    }

    @Test fun semAdaptadorNadaDeLuzes() {
        val s = MainScreen()
        assertEquals(View.GONE, s.activity.findViewById<View>(R.id.carLights).visibility)
        assertEquals(View.GONE, s.activity.findViewById<View>(R.id.carValues).visibility)
        assertEquals("Toque para escolher o adaptador", s.text(R.id.carStatus))
        s.close()
    }

    /** Com a câmera de ré automática ligada, a seta do carro chama a traseira. */
    @Test fun aSetaChamaACameraDeRe() {
        FakeCamera().use { camera ->
            val s = MainScreen(prefs = mapOf("ip" to camera.address, "autoRear" to true, "autoRearHold" to 0))
            s.advance(4_100)
            assertTrue(s.until { camera.lenses.isNotEmpty() })
            s.activity.car.onData(ObdManager.Data(right = true, bodyAt = s.now))
            assertTrue("não foi para a traseira: ${camera.lenses}", s.until { s.advance(50); camera.rear })
            s.activity.car.onData(ObdManager.Data(bodyAt = s.now))
            assertTrue("não voltou para a frontal: ${camera.lenses}", s.until { s.advance(50); !camera.rear })
            s.close()
        }
    }
}
