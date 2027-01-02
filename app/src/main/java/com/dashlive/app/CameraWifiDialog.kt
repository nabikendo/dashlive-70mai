package com.dashlive.app

import android.app.Activity
import android.os.Build
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.appcompat.app.AlertDialog

/** "Wi-Fi da câmera": a senha de que o app precisa para entrar sozinho, e a saída pelas configurações do Android. */
internal class CameraWifiDialog(
    private val a: Activity,
    private val saved: SavedWifi,
    private val accent: Int,
    private val onConnect: () -> Unit,
    private val onAndroid: () -> Unit,
    /** Mudou se o app entra sozinho, ou a rede foi esquecida. */
    private val onChanged: () -> Unit,
) {
    fun show() {
        val f = Form(a, accent)
        f.note("O app entra no Wi-Fi da câmera sem você abrir as configurações do aparelho. Na primeira vez o Android pergunta se pode: escolha a rede da câmera e toque em Conectar.")
        f.label("Senha do Wi-Fi da câmera")
        val password = f.field("de 8 a 63 caracteres", saved.password).plain()
        f.note("Nas câmeras 70mai a senha de fábrica costuma ser 12345678. Ela fica guardada só neste aparelho.")
        f.label("Nome da rede (se ficar vazio, serve qualquer 70mai)")
        val name = f.field("70mai_…", saved.name).plain()
        // antes do Android 13 ele pergunta todas as vezes: não há como entrar sozinho
        val auto = if (Build.VERSION.SDK_INT >= 33) f.check("Entrar sozinho sempre que a câmera ligar", saved.auto) else null
        f.note("Com o app aberto, o aparelho fica na câmera e pode perder a internet do Wi-Fi. Ao sair do app, ele volta para a internet.")
        lateinit var dialog: AlertDialog
        if (saved.password.isNotBlank()) f.button("Esquecer esta câmera") {
            saved.forget()
            dialog.dismiss()
            onChanged()
        }
        dialog = AlertDialog.Builder(a)
            .setTitle("Wi-Fi da câmera")
            .setView(f.view)
            .setPositiveButton("Conectar", null)
            .setNeutralButton("Wi-Fi do aparelho") { _, _ -> onAndroid() }
            .setNegativeButton("Fechar") { _, _ -> if (auto != null && auto.isChecked != saved.auto) { saved.auto = auto.isChecked; onChanged() } }
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val problem = SavedWifi.problem(password.text.toString())
            if (problem != null) { password.error = problem; password.requestFocus(); return@setOnClickListener }
            saved.password = password.text.toString()
            saved.name = name.text.toString().trim()
            auto?.let { saved.auto = it.isChecked }
            dialog.dismiss()
            onConnect()
        }
    }

    /** Campo sem corretor nem sugestões, e sem a tela de digitação cheia no celular deitado. */
    private fun EditText.plain() = apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_DONE
    }
}
