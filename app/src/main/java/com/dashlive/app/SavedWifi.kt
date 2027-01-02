package com.dashlive.app

import android.content.Context
import android.content.SharedPreferences

/**
 * Nome e senha do Wi-Fi da câmera, para o app entrar nele sozinho. Ficam só no aparelho: o arquivo é o mesmo da
 * [LastPosition], fora do backup do Google, e não entram no backup dos ajustes.
 */
internal class SavedWifi(ctx: Context) {
    private val p: SharedPreferences = ctx.getSharedPreferences(LastPosition.FILE, Context.MODE_PRIVATE)

    /** Vazio = qualquer rede 70mai; o app guarda o nome na primeira vez que entra. */
    var name: String
        get() = p.getString("cameraWifi", "")!!
        set(v) = p.edit().putString("cameraWifi", v).apply()
    var password: String
        get() = p.getString("cameraPassword", "")!!
        set(v) = p.edit().putString("cameraPassword", v).apply()
    /** Entrar sozinho sempre que a câmera ligar. */
    var auto: Boolean
        get() = p.getBoolean("cameraAuto", true)
        set(v) = p.edit().putBoolean("cameraAuto", v).apply()
    /** Já entrou uma vez a pedido do app: do Android 13 em diante ele não pergunta de novo. */
    var approved: Boolean
        get() = p.getBoolean("cameraApproved", false)
        set(v) = p.edit().putBoolean("cameraApproved", v).apply()

    fun forget() = p.edit().remove("cameraWifi").remove("cameraPassword").remove("cameraAuto").remove("cameraApproved").apply()

    companion object {
        /** Como os nomes das redes das câmeras 70mai começam. */
        const val PREFIX = "70mai"

        /** O que falta na senha digitada, ou null se ela serve (regra do WPA2: 8 a 63 letras, números ou sinais). */
        fun problem(password: String): String? = when {
            password.length !in 8..63 -> "A senha do Wi-Fi tem de 8 a 63 caracteres"
            password.any { it !in ' '..'~' } -> "A senha do Wi-Fi não tem acentos"
            else -> null
        }
    }
}
