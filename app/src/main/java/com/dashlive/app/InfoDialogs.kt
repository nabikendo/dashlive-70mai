package com.dashlive.app

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.util.Log
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import java.io.File

/**
 * As telas de texto do app: introdução, novidades, permissões, privacidade, erro da última vez, e o que sai
 * do aparelho quando a pessoa pede (copiar, compartilhar, feedback). [summary] = versão, aparelho e motor.
 */
internal class InfoDialogs(
    private val a: Activity,
    private val prefs: SharedPreferences,
    private val toast: (String) -> Unit,
    private val summary: () -> String,
) {
    private val crash = File(a.filesDir, "crash.txt")

    /** Guarda o erro de uma queda para mostrar na próxima abertura. */
    fun installCrashLogger() {
        val f = crash
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { f.writeText("DashLive ${BuildConfig.VERSION_NAME}\n" + Log.getStackTraceString(e)) }
            prev?.uncaughtException(t, e)
        }
    }

    fun showLastCrash() {
        if (!crash.exists()) return
        val text = runCatching { crash.readText() }.getOrDefault("")
        crash.delete()
        if (text.isBlank()) return
        AlertDialog.Builder(a)
            .setTitle("O app fechou na última vez")
            .setView(textView(text.take(3000), 12f, mono = true))
            .setNegativeButton("Fechar", null)
            .setNeutralButton("Copiar") { _, _ -> copy("erro", text) }
            .show()
    }

    /**
     * Primeira abertura: introdução pulável. Versão nova: novidades uma vez. Só contam como vistas quando a pessoa
     * as fecha: o Android pode recriar a tela antes disso (troca de tema, de idioma ou do tamanho da letra).
     */
    fun onboardingOrNews() {
        val seen = { prefs.edit().putBoolean("onboardingSeen", true).putString("lastSeenVersion", BuildConfig.VERSION_NAME).apply() }
        if (!prefs.getBoolean("onboardingSeen", false)) onboarding(onEnd = seen)
        else if (prefs.getString("lastSeenVersion", "") != BuildConfig.VERSION_NAME) show(StandardTexts.WHATS_NEW_TITLE, StandardTexts.WHATS_NEW, seen)
    }

    fun onboarding(page: Int = 0, onEnd: () -> Unit = {}) {
        val (title, body) = StandardTexts.ONBOARDING[page]
        val last = page == StandardTexts.ONBOARDING.lastIndex
        AlertDialog.Builder(a)
            .setTitle(title)
            .setMessage(body)
            .setPositiveButton(if (last) "Começar" else "Próximo") { _, _ -> if (last) onEnd() else onboarding(page + 1, onEnd) }
            .apply { if (!last) setNegativeButton("Pular") { _, _ -> onEnd() } }
            .setOnCancelListener { onEnd() }
            .show()
    }

    fun news() = show(StandardTexts.WHATS_NEW_TITLE, StandardTexts.WHATS_NEW)
    fun privacy() = show(StandardTexts.PRIVACY_TITLE, StandardTexts.PRIVACY)
    fun credits() = show(StandardTexts.CREDITS_TITLE, StandardTexts.CREDITS)

    fun permissions() {
        val granted = mapOf(
            "Câmera" to Manifest.permission.CAMERA,
            "Localização (GPS)" to Manifest.permission.ACCESS_FINE_LOCATION,
            "Bluetooth" to Manifest.permission.BLUETOOTH_CONNECT,
        )
        show("Permissões explicadas", StandardTexts.PERMISSIONS.joinToString("\n\n") { (name, why) ->
            val state = granted[name]?.let {
                if (a.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED) " (permitida)" else " (não permitida)"
            } ?: ""
            "• $name$state — $why"
        })
    }

    fun show(title: String, body: String, onClose: () -> Unit = {}) {
        AlertDialog.Builder(a).setTitle(title).setView(textView(body, 15f)).setPositiveButton("Fechar", null)
            .setOnDismissListener { onClose() }.show()
    }

    /** Texto que rola e pode ser selecionado. */
    fun textView(body: String, size: Float, mono: Boolean = false) = ScrollView(a).apply {
        val pad = (20 * resources.displayMetrics.density).toInt()
        addView(TextView(a).apply {
            text = body
            textSize = size
            if (mono) typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setTextColor(a.getColor(R.color.text))
            setPadding(pad, pad, pad, pad)
        })
    }

    fun copy(label: String, text: String) {
        a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))
        toast("Copiado")
    }

    fun shareText(subject: String, body: String) {
        runCatching {
            a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, body)
            }, subject))
        }
    }

    /** Abre o "Compartilhar" do Android com um arquivo do app (precisa estar num caminho do `file_paths.xml`). */
    fun shareFile(f: File, mime: String, title: String) {
        val uri = FileProvider.getUriForFile(a, "${a.packageName}.files", f)
        a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(null, uri) // leva a permissão de leitura também para a prévia
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, title))
    }

    /** Diagnóstico exportável: copiar, compartilhar texto ou arquivo .txt (sem posição/OBD). */
    fun shareDiagnostic(report: String) {
        AlertDialog.Builder(a)
            .setTitle("Diagnóstico")
            .setItems(arrayOf("Copiar", "Compartilhar texto", "Compartilhar arquivo (.txt)")) { _, i ->
                when (i) {
                    0 -> copy("diagnostico", report)
                    1 -> shareText("Diagnóstico do DashLive", report)
                    else -> {
                        val dir = File(a.cacheDir, "diagnostico").apply { mkdirs() }
                        shareFile(File(dir, "dashlive-diagnostico.txt").apply { writeText(report) }, "text/plain", "Compartilhar diagnóstico")
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** O resumo não leva segredo: sem posição, sem OBD, sem IP. */
    fun feedback() {
        val text = "DashLive ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" +
            "${Build.MANUFACTURER} ${Build.MODEL} • Android ${Build.VERSION.RELEASE}\n${summary()}\n\nDescreva o problema:\n"
        AlertDialog.Builder(a)
            .setTitle("Enviar feedback")
            .setItems(arrayOf("Abrir issue no GitHub", "Compartilhar com resumo do aparelho")) { _, i ->
                if (i == 0) open("https://github.com/${BuildConfig.UPDATE_REPO}/issues/new")
                else shareText("Feedback do DashLive", text)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    fun shareApp() = shareText(
        "DashLive 70mai",
        "DashLive: vídeo ao vivo da câmera 70mai A200 no celular/tablet, com Estrada 3D e OBD2.\n" +
            "https://github.com/${BuildConfig.UPDATE_REPO}/releases/latest",
    )

    fun open(url: String) {
        runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }
}
