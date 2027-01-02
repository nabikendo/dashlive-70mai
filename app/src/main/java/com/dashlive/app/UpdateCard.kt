package com.dashlive.app

import android.app.Activity
import android.net.ConnectivityManager
import android.view.View
import androidx.appcompat.app.AlertDialog
import com.dashlive.app.databinding.ActivityMainBinding
import java.io.File

/**
 * Atualização dentro do app, pelas Releases do GitHub: procura, mostra a versão nova no cartão (no celular,
 * num diálogo), baixa e chama o instalador do Android.
 */
internal class UpdateCard(
    private val a: Activity,
    private val b: ActivityMainBinding,
    private val cm: ConnectivityManager,
    private val phone: () -> Boolean,
    private val toast: (String) -> Unit,
    /** Sem internet: explica e, se der, chama [retry] quando ela voltar. */
    private val noInternet: (retry: () -> Unit) -> Unit,
) {
    private var release: Updater.Release? = null
    private var apk: File? = null
    private var downloading = false

    init {
        b.btnUpdate.setOnClickListener {
            val rel = release
            // celular: não há o cartão da direita
            if (phone() && rel != null) {
                AlertDialog.Builder(a).setTitle(b.updateTitle.text)
                    .setMessage(rel.notes.ifBlank { "Melhorias e correções." })
                    .setPositiveButton("Baixar e instalar") { _, _ -> toast("Baixando a atualização…"); install() }
                    .setNegativeButton("Depois", null).show()
            } else check(manual = true)
        }
        b.btnUpdateNow.setOnClickListener { install() }
        // o build de teste tem outra chave: a versão oficial não instala por cima dele
        if (BuildConfig.DEBUG) {
            b.btnUpdate.visibility = View.GONE
            b.updateGlass.visibility = View.GONE
        }
    }

    /** Procura sozinho ao abrir o app, sem incomodar se não achar. */
    fun checkOnOpen() {
        if (!BuildConfig.DEBUG && release == null) check(manual = false)
    }

    /** [manual] = o usuário tocou em "Atualizar"; mostra também as mensagens de erro e "tudo em dia". */
    fun check(manual: Boolean) {
        if (downloading) return
        if (manual) toast("Verificando atualização…")
        Thread {
            val result = Updater.check(cm, BuildConfig.VERSION_NAME)
            a.runOnUiThread {
                when (result) {
                    is Updater.Check.Available -> show(result.release)
                    Updater.Check.UpToDate -> if (manual) toast("Você já está na versão mais recente (${BuildConfig.VERSION_NAME})")
                    Updater.Check.NoInternet -> if (manual) noInternet { check(manual = true) }
                    is Updater.Check.Failed -> if (manual) toast("Não foi possível verificar: ${result.reason}")
                }
            }
        }.start()
    }

    private fun show(rel: Updater.Release) {
        release = rel
        apk = null
        val mb = if (rel.sizeBytes > 0) " • %.1f MB".format(rel.sizeBytes / 1048576.0) else ""
        b.updateGlass.visibility = View.VISIBLE
        b.updateTitle.text = "Nova versão ${rel.tag}$mb"
        b.updateNotes.text = rel.notes.ifBlank { "Melhorias e correções." }
        b.updateProgress.visibility = View.GONE
        b.btnUpdateNowText.text = "Baixar e instalar"
        b.lblUpdate.text = "Atualizar •"
        // celular: o botão só aparece quando há versão nova
        if (phone()) b.btnUpdate.visibility = View.VISIBLE
    }

    private fun install() {
        val rel = release ?: return
        // Já baixado (ex.: o usuário voltou da tela de permissão): só instala
        apk?.let { if (it.exists()) { Updater.install(a, it); return } }
        if (downloading) return
        downloading = true
        b.updateProgress.visibility = View.VISIBLE
        b.updateProgress.isIndeterminate = true
        b.btnUpdateNowText.text = "Baixando…"
        Thread {
            val got = runCatching {
                Updater.download(a, cm, rel) { pct ->
                    a.runOnUiThread {
                        if (pct >= 0) {
                            b.updateProgress.isIndeterminate = false
                            b.updateProgress.progress = pct
                            b.btnUpdateNowText.text = "Baixando… $pct%"
                        }
                    }
                }
            }
            a.runOnUiThread {
                downloading = false
                b.updateProgress.visibility = View.GONE
                got.onSuccess {
                    apk = it
                    b.btnUpdateNowText.text = "Instalar agora"
                    if (!Updater.install(a, it)) toast("Permita instalar apps do DashLive e volte para concluir.")
                }.onFailure {
                    b.btnUpdateNowText.text = "Tentar de novo"
                    if (it is Updater.NoInternet) noInternet(::install) else toast("Falha no download: ${it.message}")
                }
            }
        }.start()
    }
}
