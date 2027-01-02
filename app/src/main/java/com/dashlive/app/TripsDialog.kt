package com.dashlive.app

import android.net.Uri
import android.widget.ArrayAdapter
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.OutputStream

/** As viagens gravadas: a lista com o total e, de cada uma, os números, a reprodução, o arquivo GPX e o apagar. */
internal class TripsDialog(
    private val a: AppCompatActivity,
    private val trips: Trips,
    private val accent: () -> Int,
    private val share: (f: File, mime: String, title: String) -> Unit,
    private val toast: (String) -> Unit,
) {
    /** Durante uma reprodução, oferece parar. */
    fun show() {
        if (trips.replaying) {
            AlertDialog.Builder(a).setTitle("Reproduzindo uma viagem")
                .setPositiveButton("Parar") { _, _ -> trips.stop() }
                .setNegativeButton("Fechar", null).show()
            return
        }
        val files = trips.files()
        if (files.isEmpty()) { toast("Nenhuma viagem gravada: abra a Estrada com o GPS ligado"); return }
        fun name(f: File) = TripLog.label(f) + if (f == trips.current) " • gravando" else ""
        val rows = files.mapTo(ArrayList(), ::name)
        val adapter = ArrayAdapter(a, android.R.layout.simple_list_item_1, rows)
        val dialog = AlertDialog.Builder(a)
            .setTitle(count(files.size))
            .setAdapter(adapter) { _, i -> details(files[i]) }
            .setNeutralButton("Apagar todas") { _, _ ->
                ask(if (files.size == 1) "Apagar a viagem gravada?" else "Apagar as ${files.size} viagens gravadas?") { delete(files) }
            }
            .setNegativeButton("Fechar", null)
            .show()
        // são muitos pontos (um por segundo): a lista abre na hora e os números entram um a um
        Thread {
            var meters = 0.0
            for ((i, f) in files.withIndex()) {
                if (!dialog.isShowing) return@Thread
                val s = TripLog.summary(f) ?: continue
                meters += s.distanceM
                a.runOnUiThread { rows[i] = "${name(f)}\n${TripLog.summaryText(s)}"; adapter.notifyDataSetChanged() }
            }
            if (meters > 0) a.runOnUiThread { dialog.setTitle("${count(files.size)} • ${TripLog.km(meters)}") }
        }.start()
    }

    private fun count(n: Int) = if (n == 1) "1 viagem" else "$n viagens"

    private fun details(f: File) {
        val s = TripLog.summary(f) ?: return toast("Viagem sem pontos: ${TripLog.label(f)}")
        lateinit var dialog: AlertDialog
        fun then(act: () -> Unit): () -> Unit = { dialog.dismiss(); act() }
        val form = Form(a, accent())
        for (line in TripLog.details(s)) form.line(line)
        form.button("Reproduzir na Estrada", then { trips.start(f) })
        form.button("Compartilhar (GPX)", then { shareGpx(f) })
        form.button("Salvar em arquivo (GPX)…", then {
            saving = f
            runCatching { save.launch(f.nameWithoutExtension + ".gpx") }.onFailure { toast("Não foi possível abrir o seletor de arquivo") }
        })
        form.note("O GPX abre no Google Earth, no OsmAnd e em outros apps de mapa. Ele leva o trajeto com data, hora e velocidade: quem receber sabe por onde você passou.")
        form.button("Apagar esta viagem", then { ask("Apagar a viagem de ${TripLog.label(f)}?") { delete(listOf(f)) } })
        dialog = AlertDialog.Builder(a).setTitle(TripLog.label(f)).setView(form.view).setNegativeButton("Fechar", null).show()
    }

    // ---------------------------------------------------------------- arquivo

    /** Cópias para compartilhar: só a última fica, e some quando uma viagem é apagada. */
    private val exports get() = File(a.cacheDir, "viagens")

    private fun shareGpx(f: File) {
        val gpx = File(exports, f.nameWithoutExtension + ".gpx")
        write(f, open = { exports.deleteRecursively(); exports.mkdirs(); gpx.outputStream() }) { share(gpx, GPX, "Compartilhar viagem") }
    }

    private var saving: File? = null
    private val save = a.registerForActivityResult(ActivityResultContracts.CreateDocument(GPX)) { uri: Uri? ->
        val f = saving
        saving = null
        if (uri != null && f != null) write(f, open = { a.contentResolver.openOutputStream(uri)!! }) { toast("Viagem salva") }
    }

    /** Escreve a viagem fora da tela e avisa na tela: [then] se deu certo. */
    private fun write(f: File, open: () -> OutputStream, then: () -> Unit) {
        Thread {
            val done = runCatching { open().bufferedWriter().use { TripLog.writeGpx(TripLog.parse(f.readText()), f, it) } }
            a.runOnUiThread { if (done.isSuccess) then() else toast("A viagem não foi salva: ${done.exceptionOrNull()?.message}") }
        }.start()
    }

    // ---------------------------------------------------------------- apagar

    private fun ask(question: String, act: () -> Unit) {
        AlertDialog.Builder(a).setTitle(question).setMessage("Não dá para desfazer.")
            .setPositiveButton("Apagar") { _, _ -> act() }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun delete(files: List<File>) {
        trips.delete(files)
        exports.deleteRecursively()
        if (trips.files().isNotEmpty()) show() else toast("Nenhuma viagem guardada")
    }

    private companion object { const val GPX = "application/gpx+xml" }
}
