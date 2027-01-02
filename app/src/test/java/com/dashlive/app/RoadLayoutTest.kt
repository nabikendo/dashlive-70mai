package com.dashlive.app

import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.widget.TextView
import com.dashlive.app.adas.AdasState
import com.dashlive.app.adas.FcwLevel
import com.dashlive.app.adas.FcwResult
import com.dashlive.app.adas.FcwTarget
import com.dashlive.app.adas.LdwResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** O que é para ler dirigindo não pode ficar por baixo de outra coisa, em nenhuma combinação de tela e estilo. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = TABLET)
class RoadLayoutTest {

    private fun crash(level: FcwLevel) = AdasState(
        FcwResult(level, FcwTarget(Tracked(1, Kind.TRUCK, 0.4f, 0.4f, 0.6f, 0.6f, 18f, 0f), 9.9f, 0.8f), null), LdwResult.NONE,
    )

    /** O estado de cada vez, do vazio ao pior caso, com o texto mais comprido de cada aviso. */
    private val cases: List<Pair<String, (MainScreen) -> Unit>> = listOf(
        "nada" to {},
        "radar" to { it.overlay.notice = Notice(Notice.Kind.RADAR, "Radar em 300 m", "Limite 110 km/h", urgent = true) },
        "andou" to { it.overlay.notice = Notice(Notice.Kind.LEAD_MOVED, "O carro da frente andou") },
        "curva" to { it.overlay.notice = Notice(Notice.Kind.CURVE_LEFT, "Curva fechada à esquerda", "em 200 m", urgent = true) },
        "pare" to { it.overlay.notice = Notice(Notice.Kind.STOP, "PARE", "placa à frente", urgent = true) },
        "limite" to { it.overlay.notice = Notice(Notice.Kind.OVER_LIMIT, "Acima do limite", "Máximo 110 km/h", urgent = true) },
        "motor" to { it.overlay.notice = Notice(Notice.Kind.ENGINE, "Motor muito quente: 117 °C", "Pare em lugar seguro e desligue", urgent = true) },
        "bateria" to { it.overlay.notice = Notice(Notice.Kind.BATTERY, "Bateria não está carregando", "12,1 V com o motor ligado", urgent = true) },
        "tanque" to { it.overlay.notice = Notice(Notice.Kind.FUEL, "Tanque baixo: 12%") },
        "lombada" to { it.overlay.notice = Notice(Notice.Kind.BUMP, "Lombada em 120 m") },
        "colisao" to { it.overlay.show(crash(FcwLevel.INFO)) },
        "freie" to { it.overlay.show(crash(FcwLevel.CRITICAL)) },
    )

    private fun MainScreen.boxes(): Map<String, RectF> {
        val root = activity.window.decorView
        fun view(id: Int): RectF? = activity.findViewById<View>(id).takeIf { it.isShown && it.width > 0 }?.let { v ->
            val at = IntArray(2); v.getLocationInWindow(at)
            RectF(Rect(at[0], at[1], at[0] + v.width, at[1] + v.height))
        }
        return listOf(
            "aviso" to overlay.bannerRect, "cartão da velocidade" to road.card.rect, "luzes" to road.lightsRect,
            "botão de estilo" to road.toggleRect, "botão dia/noite" to road.dayRect, "mensagem" to road.messageRect,
            "estado do vídeo" to view(R.id.overlay), "selo ao vivo" to view(R.id.livePill), "nome da câmera" to view(R.id.mainLabel),
            "painel da direita" to view(R.id.sidePanel), "barra de baixo" to view(R.id.dock), "sair da tela cheia" to view(R.id.btnExitFs),
        ).mapNotNull { (n, r) -> r?.takeIf { !it.isEmpty }?.let { n to RectF(it) } }.toMap().onEach { (n, r) ->
            assertTrue("$n sai da tela: $r", r.left >= 0 && r.top >= 0 && r.right <= root.width && r.bottom <= root.height)
        }
    }

    private fun check(style: String, fullscreen: Boolean, live: Boolean) {
        val s = MainScreen(prefs = mapOf("roadStyle" to style))
        if (fullscreen) s.activity.findViewById<View>(R.id.btnFullscreen).performClick()
        val status = s.activity.findViewById<TextView>(R.id.overlay)
        if (live) {
            s.activity.findViewById<View>(R.id.livePill).visibility = View.VISIBLE
            s.activity.findViewById<TextView>(R.id.liveText).text = "AO VIVO • SEM GRAVAR"
            status.visibility = View.GONE
        } else status.text = "Fora do Wi-Fi da câmera\nToque aqui para escolher o Wi-Fi da câmera"
        s.advance(500)
        for ((case, set) in cases) {
            s.advance(100)
            s.road.apply {
                speedKmh = 118f; limitKmh = 110; overLimit = true
                street = "Avenida Presidente Juscelino Kubitschek de Oliveira • 4 faixas"
                ahead = "curva à esquerda em 200 m • 2 radares, o próximo em 300 m • semáforo em 120 m"
                turnLeft = true; lowBeam = true
                // no aparelho a cena é 3D e o botão dia/noite aparece; aqui só o painel por cima dela
                scene3d = style == "scene"; dayLabel = "Noite"
                message = if (case == "nada") "Falha na detecção: não foi possível alocar memória para o modelo neste aparelho" else "Procurando veículos…"
            }
            s.overlay.notice = null
            s.overlay.show(AdasState.NONE)
            set(s)
            s.draw()
            val boxes = s.boxes()
            assertEquals("$case: o aviso", case != "nada", "aviso" in boxes)
            val list = boxes.toList()
            for (i in list.indices) for (j in i + 1 until list.size) {
                val (a, ra) = list[i]; val (b, rb) = list[j]
                assertTrue("$case: $a $ra por cima de $b $rb", !RectF.intersects(ra, rb))
            }
        }
        s.close()
    }

    @Test fun tabletCena() = check("scene", fullscreen = false, live = true)
    @Test fun tabletSobreOVideo() = check("video", fullscreen = false, live = true)
    @Test fun tabletTelaCheia() = check("video", fullscreen = true, live = true)
    @Test fun tabletSemCamera() = check("scene", fullscreen = true, live = false)
    @Test @Config(sdk = [34], qualifiers = PHONE) fun celularCena() = check("scene", fullscreen = false, live = true)
    @Test @Config(sdk = [34], qualifiers = PHONE) fun celularSobreOVideo() = check("video", fullscreen = false, live = true)
    @Test @Config(sdk = [34], qualifiers = PHONE) fun celularTelaCheia() = check("video", fullscreen = true, live = true)
    @Test @Config(sdk = [34], qualifiers = PHONE) fun celularSemCamera() = check("scene", fullscreen = false, live = false)
}
