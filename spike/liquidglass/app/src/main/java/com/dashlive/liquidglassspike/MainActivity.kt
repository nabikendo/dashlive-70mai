package com.dashlive.liquidglassspike

import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.wexpa.liquidglass.LiquidGlassView

/**
 * Spike isolado do LiquidGlass 2.0 numa tela Views escura, estilo DashLive.
 *
 * Não é o app: serve para Nabi ver o vidro no aparelho real e medir o custo
 * antes de qualquer salto de toolchain no DashLive. Ver docs/LIQUIDGLASS-PILOTO.md.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val vidro = findViewById<LiquidGlassView>(R.id.vidro)
        val estado = findViewById<TextView>(R.id.estado)
        var cliques = 0
        var claro = false

        // Filhos hospedados pelo LiquidGlassView mantêm id, clique e foco:
        // alcançar pelo findViewById, como aqui (getChildAt não os mostra).
        findViewById<Button>(R.id.botaoCamera).setOnClickListener {
            cliques++
            estado.text = "Câmera tocada ($cliques) — clique dentro do vidro funciona"
        }
        findViewById<Button>(R.id.botaoEstrada).setOnClickListener {
            cliques++
            estado.text = "Estrada tocada ($cliques) — clique dentro do vidro funciona"
        }
        val botaoVidro = findViewById<Button>(R.id.botaoVidro)
        botaoVidro.setOnClickListener {
            claro = !claro
            // clarity: 0 = regular, 1 = clear (mais transparente), -1 = mais sólido.
            vidro.clarity = if (claro) 1f else 0f
            botaoVidro.text = if (claro) "Vidro: clear" else "Vidro: regular"
            estado.text = if (claro) {
                "Vidro clear: repare na leitura do texto no carro"
            } else {
                "Vidro regular: repare na leitura do texto no carro"
            }
        }
    }
}
