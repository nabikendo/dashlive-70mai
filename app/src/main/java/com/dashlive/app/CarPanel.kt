package com.dashlive.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.dashlive.app.databinding.ActivityMainBinding
import java.io.File

/**
 * O carro pelo adaptador OBD2 (ELM327): conexão, cartão "Carro" com os valores e as luzes, e o menu do
 * adaptador. A velocidade, as luzes e os avisos seguem para quem usa ([onSpeed], [onLights], [onTurn], [onAlert]).
 */
@SuppressLint("MissingPermission") // tudo daqui passa antes por allowed()
internal class CarPanel(
    private val a: Activity,
    private val b: ActivityMainBinding,
    private val prefs: SharedPreferences,
    private val handler: Handler,
    private val toast: (String) -> Unit,
    /** O adaptador conectou e o carro respondeu. */
    private val onConnected: () -> Unit,
    private val onSpeed: (kmh: Float) -> Unit,
    /** Setas e faróis agora; [Lights.known] = o carro está informando os faróis. */
    private val onLights: (Lights) -> Unit,
    /** A seta ligou ou desligou (qualquer lado). */
    private val onTurn: (on: Boolean) -> Unit,
    /** Motor quente, bateria ou tanque. */
    private val onAlert: (CarAlerts.Alert) -> Unit,
) {
    data class Lights(
        val left: Boolean = false, val right: Boolean = false,
        val low: Boolean = false, val high: Boolean = false, val known: Boolean = false,
    )

    private var obd: ObdManager? = null
    private var lights = Lights()
    private val alerts = CarAlerts()

    private var address: String
        get() = prefs.getString("obdAddr", "")!!
        set(v) = prefs.edit().putString("obdAddr", v).apply()
    private var name: String
        get() = prefs.getString("obdName", "")!!
        set(v) = prefs.edit().putString("obdName", v).apply()

    private fun allowed() = Build.VERSION.SDK_INT < 31 ||
        a.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun start() {
        if (obd != null || address.isBlank()) return
        if (!allowed()) { showStatus("Toque para permitir o Bluetooth", false); return }
        obd = ObdManager(
            a, address,
            onState = { text, ok ->
                a.runOnUiThread {
                    if (obd == null) return@runOnUiThread
                    showStatus(if (ok) "$name • conectado" else text, ok)
                    if (ok) onConnected()
                }
            },
            onData = { d -> a.runOnUiThread { if (obd != null) onData(d) } },
        ).also { it.start() }
    }

    fun stop() {
        obd?.stop()
        obd = null
        handler.removeCallbacks(blink)
        b.carLights.visibility = View.GONE
        show(Lights())
    }

    /** O pedido de permissão do Bluetooth foi respondido. */
    fun onPermission(granted: Boolean) {
        if (granted) menu() else toast("Sem a permissão de Bluetooth o DashLive não consegue falar com o adaptador OBD2.")
    }

    // ---------------------------------------------------------------- cartão

    private fun showStatus(text: String, ok: Boolean) {
        b.carStatus.text = text
        b.carDot.setBackgroundResource(if (ok) R.drawable.bg_ok_dot else R.drawable.bg_warn_dot)
        if (!ok) {
            b.carValues.visibility = View.GONE
            b.carVolts.text = ""
            b.carLights.visibility = View.GONE
            show(Lights())
        }
    }

    internal fun onData(d: ObdManager.Data) {
        b.carValues.visibility = View.VISIBLE
        b.carSpeed.text = d.speed?.toString() ?: "--"
        b.carRpm.text = d.rpm?.toString() ?: "--"
        b.carTemp.text = d.coolant?.toString() ?: "--"
        b.carFuel.text = d.fuel?.toString() ?: "--"
        b.carVolts.text = d.volts?.let { "%.1f V".format(it) } ?: ""
        val now = SystemClock.elapsedRealtime()
        if (d.speed != null) onSpeed(d.speed.toFloat())
        alerts.update(now, d).forEach(onAlert)
        b.carTemp.setTextColor(a.getColor(if (alerts.engineHot) R.color.live else R.color.text))
        b.carFuel.setTextColor(a.getColor(if (alerts.fuelLow) R.color.warn else R.color.text))
        b.carVolts.setTextColor(a.getColor(if (alerts.batteryLow) R.color.warn else R.color.text_muted))
        // Setas e faróis (Ford Ka). A 0x3B3 chega ~2x/s e manda no liga/desliga; a 0x3C3 (a cada ~3 s)
        // só diz se é farol baixo ou alto. Mensagem velha (escuta perdida, ignição desligada) = apagado.
        val bodyOk = d.bodyAt > 0 && now - d.bodyAt < 3000
        val beamsOk = d.beamsAt > 0 && now - d.beamsAt < 10_000
        val high = beamsOk && d.highBeam && (!bodyOk || d.lights)
        val low = !high && (if (bodyOk) d.lights else beamsOk && d.lowBeam)
        b.carLights.visibility = if (d.bodyAt > 0 || d.beamsAt > 0) View.VISIBLE else View.GONE
        show(Lights(bodyOk && d.left, bodyOk && d.right, low, high, known = bodyOk || beamsOk))
    }

    private fun show(l: Lights) {
        val was = lights
        lights = l
        if ((was.left || was.right) != (l.left || l.right)) onTurn(l.left || l.right)
        b.carLowBeam.alpha = if (l.low) 1f else OFF
        b.carHighBeam.alpha = if (l.high) 1f else OFF
        onLights(l)
        blink.run()
    }

    /** Pisca das setas no cartão, no ritmo do carro (o RoadView pisca no mesmo relógio). */
    private val blink: Runnable = object : Runnable {
        override fun run() {
            handler.removeCallbacks(this)
            val on = RoadView.blinkOn()
            b.carTurnLeft.alpha = if (lights.left && on) 1f else OFF
            b.carTurnRight.alpha = if (lights.right && on) 1f else OFF
            if (lights.left || lights.right) handler.postDelayed(this, 60)
        }
    }

    // ---------------------------------------------------------------- menu do adaptador

    /** Toque no cartão "Carro": escolher o adaptador pareado, descobrir sinais ou esquecer. */
    fun menu() {
        if (!allowed()) {
            if (Build.VERSION.SDK_INT >= 31) a.requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQUEST)
            return
        }
        val bt = a.getSystemService(BluetoothManager::class.java)?.adapter
        if (bt == null) { toast("Este tablet não tem Bluetooth"); return }
        if (!bt.isEnabled) { toast("Ligue o Bluetooth do tablet"); openBtSettings(); return }
        fun looksObd(n: String?) = n != null && Regex("OBD|ELM|V-?LINK|VGATE|KONNWEI", RegexOption.IGNORE_CASE).containsMatchIn(n)
        val devices = runCatching { bt.bondedDevices.toList() }.getOrDefault(emptyList()).sortedByDescending { looksObd(it.name) }
        val items = ArrayList<Pair<String, () -> Unit>>()
        // depois de algumas falhas as tentativas ficam espaçadas (até 2 min): isto tenta já
        if (address.isNotBlank() && obd?.connected != true) items += "Tentar conectar agora ($name)" to { stop(); start() }
        for (d in devices) {
            val n = d.name ?: d.address
            items += (if (d.address == address) "✓  $n" else n) to {
                address = d.address
                name = n
                stop()
                start()
            }
        }
        items += "Parear um adaptador novo…" to {
            toast("Pareie o adaptador (costuma aparecer como OBDII; senha 1234 ou 0000) e volte aqui.")
            openBtSettings()
        }
        if (obd?.connected == true) items += "Descobrir sinais (seta, farol)…" to { sniff() }
        if (address.isNotBlank()) items += "Esquecer o adaptador" to {
            stop()
            address = ""; name = ""
            showStatus("Toque para escolher o adaptador", false)
        }
        AlertDialog.Builder(a)
            .setTitle("Adaptador OBD2 (ELM327) pareado")
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun openBtSettings() {
        runCatching { a.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
    }

    /**
     * Seta e farol não fazem parte do OBD2 padrão. Este modo grava tudo o que passa na rede do carro enquanto
     * a pessoa liga seta/farol na ordem pedida; depois o arquivo é analisado para achar quais mensagens mudam.
     */
    private fun sniff() {
        val o = obd ?: return
        val pad = (24 * a.resources.displayMetrics.density).toInt()
        val tv = TextView(a).apply {
            textSize = 22f
            setTextColor(a.getColor(R.color.text))
            setPadding(pad, pad, pad, pad)
        }
        val dlg = AlertDialog.Builder(a)
            .setTitle("Descobrir sinais do carro")
            .setView(tv)
            .setNegativeButton("Fechar", null)
            .setCancelable(false)
            .show()
        var done = false
        val t0 = SystemClock.elapsedRealtime()
        o.sniffPhase = SNIFF_STEPS[0].name
        o.recordSignals(File(a.getExternalFilesDir(null), "obd_sinais.txt"), SNIFF_SECONDS) { msg ->
            a.runOnUiThread {
                done = true
                tv.textSize = 16f
                tv.text = "Pronto!\n$msg\n\nCom o tablet no PC, o Claude lê esse arquivo e procura a seta e o farol."
            }
        }
        // bipe a cada passo novo: com a mão na alavanca não dá para ficar olhando a tela
        val beeper = runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90) }.getOrNull()
        var lastStep = -1
        handler.post(object : Runnable {
            override fun run() {
                if (done || !dlg.isShowing) { beeper?.release(); return }
                val s = ((SystemClock.elapsedRealtime() - t0) / 1000).toInt()
                val i = SNIFF_STEPS.indexOfLast { it.atS <= s }
                val step = SNIFF_STEPS[i]
                if (i != lastStep && s < SNIFF_SECONDS) {
                    if (lastStep >= 0) beeper?.startTone(ToneGenerator.TONE_PROP_BEEP2, 250)
                    lastStep = i
                }
                o.sniffPhase = step.name
                val next = SNIFF_STEPS.getOrNull(i + 1)
                val title = "Passo ${i + 1} de ${SNIFF_STEPS.size}\n\n${step.text}\n\n"
                tv.text = when {
                    s >= SNIFF_SECONDS -> "Salvando…"
                    next != null -> title + "Próximo passo em ${next.atS - s} s"
                    else -> title + "Termina em ${SNIFF_SECONDS - s} s"
                }
                handler.postDelayed(this, 250)
            }
        })
    }

    // no fim da classe: precisa do blink já criado
    init {
        b.carCard.setOnClickListener { menu() }
        if (address.isNotBlank()) showStatus(name, false)
    }

    private class Step(val atS: Int, val name: String, val text: String)

    companion object {
        const val REQUEST = 43
        /** Transparência de uma luz do painel apagada. */
        private const val OFF = 0.15f
        private const val SNIFF_SECONDS = 72
        private val SNIFF_STEPS = listOf(
            Step(0, "parado", "Carro ligado e parado.\nNão mexa em nada."),
            Step(12, "seta_esq", "AGORA: ligue a SETA DA ESQUERDA"),
            Step(24, "seta_dir", "AGORA: desligue a seta e ligue a SETA DA DIREITA"),
            Step(36, "farol_baixo", "AGORA: desligue a seta e ligue o FAROL BAIXO"),
            Step(48, "farol_alto", "AGORA: ligue o FAROL ALTO"),
            Step(60, "desligado", "AGORA: desligue os faróis.\nNão mexa em mais nada."),
        )
    }
}
