package com.dashlive.app

import android.content.SharedPreferences

/** De onde vem o vídeo: endereço da câmera, caminho RTSP e o que foi escolhido em Câmeras e nos Ajustes (fica salvo). */
internal class CameraSource(private val prefs: SharedPreferences) {
    /** IP digitado nos Ajustes; vazio = o gateway do Wi-Fi da câmera ([detectedIp]). */
    var ip: String
        get() = prefs.getString("ip", "")!!
        set(v) = prefs.edit().putString("ip", v).apply()
    var customUrl: String
        get() = prefs.getString("custom", "")!!
        set(v) = prefs.edit().putString("custom", v).apply()
    var forceTcp: Boolean
        get() = prefs.getBoolean("tcp", false)
        set(v) = prefs.edit().putBoolean("tcp", v).apply()
    /** Caminho RTSP da tela grande (na A200 todos entregam a lente ativa). */
    var mainPath: String
        get() = prefs.getString("mainPath", PATHS[0].second)!!
        set(v) = prefs.edit().putString("mainPath", v).apply()
    /** Caminho RTSP da segunda câmera, parada (ver [SecondVideo]). */
    var rearPath: String
        get() = prefs.getString("rearPath", PATHS[1].second)!!
        set(v) = prefs.edit().putString("rearPath", v).apply()

    /** Câmera do próprio celular no lugar da A200 (teste). */
    var phoneCam = false
    var detectedIp: String? = null

    val address: String get() = ip.ifBlank { detectedIp ?: "192.168.0.1" }
    val url: String get() = customUrl.ifBlank { "rtsp://$address:554$mainPath" }
    /** Endereço digitado à mão: não depende de reconhecer o Wi-Fi da câmera. */
    val manual: Boolean get() = ip.isNotBlank() || customUrl.isNotBlank()
    /** É a A200, com lentes para trocar e estado para perguntar. */
    val isA200: Boolean get() = !phoneCam && customUrl.isBlank()

    fun reset() {
        ip = ""; customUrl = ""; forceTcp = false
        mainPath = PATHS[0].second; rearPath = PATHS[1].second
    }

    companion object {
        /** Todos os caminhos de vídeo que o app oficial da 70mai conhece. */
        val PATHS = listOf(
            "Canal 12 (principal)" to "/livestream/12",
            "Canal 13" to "/livestream/13",
            "Fonte av1" to "/liveRTSP/av1",
            "Fonte av2" to "/liveRTSP/av2",
            "Fonte av4" to "/liveRTSP/av4",
            "Fonte av5" to "/liveRTSP/av5",
            "Fonte v1" to "/liveRTSP/v1",
        )

        fun nameOf(path: String) = PATHS.firstOrNull { it.second == path }?.first ?: path
    }
}
