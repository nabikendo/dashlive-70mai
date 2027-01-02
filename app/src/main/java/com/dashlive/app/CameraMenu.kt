package com.dashlive.app

import android.app.Activity
import android.content.SharedPreferences
import androidx.appcompat.app.AlertDialog

/** Botão Câmeras: a lente (frontal, traseira ou as duas se revezando), o caminho RTSP e a câmera do celular. */
internal class CameraMenu(
    private val a: Activity,
    private val prefs: SharedPreferences,
    private val source: CameraSource,
    private val lens: LensControl,
    private val state: CameraState,
    private val toast: (String) -> Unit,
    /** A lente ou a fonte do vídeo mudou. */
    private val onChanged: () -> Unit,
    /** As duas lentes passaram a se revezar. */
    private val onAlternating: () -> Unit,
    /** Abre a janela flutuante; null = este aparelho não tem. */
    private val onFloat: () -> (() -> Unit)?,
) {
    fun lensName() = when {
        lens.alternating -> "Alternando frontal e traseira (a cada ${lens.altSeconds} s)"
        lens.chosenRear -> "Traseira"
        else -> "Frontal"
    }

    /** Nome da tela grande: a lente e, se não for o caminho padrão, o caminho RTSP. */
    fun name() = when {
        source.customUrl.isNotBlank() -> "Endereço personalizado"
        source.mainPath == CameraSource.PATHS[0].second -> lensName()
        else -> "${lensName()} • ${CameraSource.nameOf(source.mainPath)}"
    }

    fun show() {
        // a câmera diz se a traseira está ligada nela
        val rearOff = state.rearConnected == false
        fun needsRear(act: () -> Unit): () -> Unit = { if (rearOff) toast("A câmera traseira não está conectada na A200") else act() }
        val items = listOf(
            "Câmera frontal" to { choose(rear = false) },
            (if (rearOff) "Câmera traseira (desconectada)" else "Câmera traseira") to needsRear { choose(rear = true) },
            "Endereço de vídeo (avançado)" to ::pickPath,
            "Celular: câmera traseira (teste)" to ::usePhone,
            (if (rearOff) "Alternar frontal e traseira (traseira desconectada)" else "Alternar frontal e traseira") to needsRear(::pickInterval),
        )
        val now = when {
            source.phoneCam -> 3
            lens.alternating -> 4
            source.customUrl.isNotBlank() -> -1
            lens.chosenRear -> 1
            else -> 0
        }
        pick("Câmera", items.map { it.first }, now, "Fechar", extra = onFloat()?.let { "Janela flutuante" to it }) { items[it].second() }
    }

    private fun choose(rear: Boolean) {
        if (source.phoneCam) setPhone(false)
        lens.choose(rear)
        source.customUrl = ""
        onChanged()
    }

    /** Intervalo da alternância entre frontal e traseira (sem reconectar: a troca leva ~0,4 s). */
    private fun pickInterval() {
        val seconds = listOf(3, 5, 10)
        pick("Alternar frontal e traseira", seconds.map { "a cada $it s" }, seconds.indexOf(lens.altSeconds).coerceAtLeast(0), "Cancelar") {
            if (!source.isA200) toast("Alternância só com a A200 (sem Endereço personalizado)")
            else { lens.alternate(seconds[it]); onAlternating() }
        }
    }

    /** Lista os caminhos RTSP da câmera (na A200 todos entregam a lente ativa). */
    private fun pickPath() {
        val paths = CameraSource.PATHS
        pick("Câmera da tela grande", paths.map { it.first }, paths.indexOfFirst { it.second == source.mainPath }, "Fechar") {
            source.mainPath = paths[it].second
            source.customUrl = ""
            onChanged()
        }
    }

    /** Troca para a câmera traseira do celular (teste); a escolha fica salva até voltar para a A200. */
    private fun usePhone() {
        setPhone(true)
        source.customUrl = ""
        onChanged()
    }

    private fun setPhone(on: Boolean) {
        source.phoneCam = on
        prefs.edit().putBoolean("phoneCamTest", on).apply()
    }

    private fun pick(title: String, names: List<String>, now: Int, cancel: String, extra: Pair<String, () -> Unit>? = null, act: (Int) -> Unit) {
        AlertDialog.Builder(a)
            .setTitle(title)
            .setSingleChoiceItems(names.toTypedArray(), now) { d, i -> d.dismiss(); act(i) }
            .setNegativeButton(cancel, null)
            .apply { extra?.let { (name, run) -> setNeutralButton(name) { _, _ -> run() } } }
            .show()
    }
}
