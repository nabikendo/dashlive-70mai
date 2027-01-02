package com.dashlive.app

import android.app.Activity
import android.os.Handler
import android.os.SystemClock
import androidx.appcompat.app.AlertDialog
import java.io.File

/**
 * Viagens da Estrada: grava enquanto ela está aberta ([recording]) e reproduz uma gravada, com o carro
 * andando pelo mapa na velocidade daquele dia e sem usar o GPS. Se o app sai da frente no meio, a
 * reprodução espera e continua do mesmo ponto na volta.
 *
 * [onPoint] recebe a posição da viagem reproduzida, 4 vezes por segundo; [onChanged] avisa que a
 * reprodução começou ou acabou ([replaying]).
 */
internal class Trips(
    private val a: Activity,
    private val handler: Handler,
    private val onPoint: (TripPoint) -> Unit,
    private val onChanged: () -> Unit,
    private val toast: (String) -> Unit,
) {
    private val dir by lazy { File(a.getExternalFilesDir(null), "viagens").apply { mkdirs() } }
    private val keeper by lazy { TripKeeper(dir) }
    private var player: TripPlayer? = null

    val replaying: Boolean get() = player != null

    /** Estrada aberta = gravando (os pontos chegam por [record]). */
    var recording = false
        set(on) {
            field = on
            if (!on) keeper.stop()
        }

    /** Ponto do GPS: entra na viagem se a Estrada está aberta e não é uma reprodução. */
    fun record(lat: Double, lon: Double, speedKmh: Float?, bearing: Float?) {
        if (recording && !replaying) {
            keeper.add(SystemClock.elapsedRealtime(), System.currentTimeMillis(), lat, lon, speedKmh, bearing)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            val p = (player ?: return).at(SystemClock.elapsedRealtime())
            if (p == null) { stop(); toast("Fim da viagem gravada"); return }
            onPoint(p)
            handler.postDelayed(this, 250)
        }
    }

    fun start(f: File) {
        val pl = runCatching { TripPlayer(TripLog.parse(f.readText())) }.getOrNull()
        if (pl == null || pl.durationMs <= 0L) { toast("Viagem sem pontos: ${f.name}"); return }
        keeper.stop() // a reprodução não é uma viagem nova
        player = pl
        onChanged()
        onStart()
        toast("Reproduzindo ${title(f)}")
    }

    fun stop() {
        if (player == null) return
        player = null
        handler.removeCallbacks(tick)
        onChanged()
    }

    /** O app voltou para a frente: a reprodução continua de onde parou. */
    fun onStart() {
        val pl = player ?: return
        pl.resume(SystemClock.elapsedRealtime())
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    /** O app saiu da frente: a reprodução espera. */
    fun onStop() {
        player?.pause(SystemClock.elapsedRealtime())
        handler.removeCallbacks(tick)
    }

    fun close() = keeper.stop()

    private fun title(f: File) = f.name.removePrefix("viagem_").removeSuffix(".csv")

    /** Lista das viagens gravadas; durante uma reprodução, oferece parar. */
    fun show() {
        if (replaying) {
            AlertDialog.Builder(a).setTitle("Reproduzindo uma viagem")
                .setPositiveButton("Parar") { _, _ -> stop() }
                .setNegativeButton("Fechar", null).show()
            return
        }
        val files = TripLog.list(dir)
        if (files.isEmpty()) { toast("Nenhuma viagem gravada: abra a Estrada com o GPS ligado"); return }
        val names = files.map { f ->
            val sum = runCatching { TripLog.summary(TripLog.parse(f.readText())) }.getOrNull()
            if (sum == null) title(f) else "${title(f)} • ${TripLog.summaryText(sum)}"
        }.toTypedArray<CharSequence>()
        AlertDialog.Builder(a).setTitle("Reproduzir viagem")
            .setItems(names) { _, i -> start(files[i]) }
            .setNegativeButton("Cancelar", null).show()
    }
}
