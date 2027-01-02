package com.dashlive.app

import android.content.SharedPreferences
import android.os.Build
import android.view.Display
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.wexpa.liquidglass.Glass
import com.wexpa.liquidglass.glassBackground

/** A aparência da janela e a trava de abertura: taxa de atualização, brilho, vidro, cor e privacidade. */
internal class ScreenLook(private val a: AppCompatActivity, private val prefs: SharedPreferences) {
    private val window get() = a.window
    private val economy get() = prefs.getBoolean("economyMode", false)
    /** Trava biométrica já liberada nesta abertura. */
    private var unlocked = false

    private val display: Display?
        get() = if (Build.VERSION.SDK_INT >= 30) a.display else @Suppress("DEPRECATION") a.windowManager.defaultDisplay

    /**
     * Cor dos títulos: a do papel de parede (Android 12+) ou a do app. A base escura continua: é tela de
     * carro, não pode clarear com o papel de parede.
     */
    val accent: Int
        get() {
            val own = a.getColor(R.color.primary)
            if (Build.VERSION.SDK_INT < 31 || !prefs.getBoolean("dynamicTheme", true)) return own
            return runCatching { a.getColor(android.R.color.system_accent1_200) }.getOrDefault(own)
        }

    /** Taxas que a tela deste aparelho reporta (Hz). */
    fun offeredRates(): List<Int> = DisplayRates.offered(display?.supportedModes?.map { it.refreshRate } ?: emptyList())

    /**
     * 90/120 FPS: escolhe um modo que o aparelho reporta (mesma resolução, taxa pedida);
     * economia limita a 60 Hz. Aparelho de taxa única: não mexe em nada.
     */
    fun applyRefreshRate() {
        val display = display ?: return
        val modes = display.supportedModes ?: return
        val target = DisplayRates.effective(offeredRates(), prefs.getInt("refreshRate", 0), economy)
        val now = display.mode
        fun rate(m: Display.Mode) = kotlin.math.round(m.refreshRate).toInt()
        val id = if (target == null) 0 else {
            val m = modes.firstOrNull { rate(it) == target && it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
                ?: modes.firstOrNull { rate(it) == target } ?: return
            m.modeId
        }
        val lp = window.attributes
        if (lp.preferredDisplayModeId != id) {
            lp.preferredDisplayModeId = id
            window.attributes = lp
        }
    }

    /**
     * Brilho: com a Estrada aberta à noite ([nightRoad]) a tela baixa, para não ofuscar (ligado por padrão);
     * na economia há um teto de 60%. Fora disso, vale o brilho do sistema; numa janela flutuante ([floating])
     * também, porque o brilho pedido valeria para a tela toda, com o outro app.
     */
    fun applyBrightness(nightRoad: Boolean, floating: Boolean) {
        val target = when {
            floating -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            nightRoad && prefs.getBoolean("nightDim", true) -> 0.2f
            economy -> 0.6f
            else -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        val lp = window.attributes
        if (lp.screenBrightness != target) {
            lp.screenBrightness = target
            window.attributes = lp
        }
    }

    /**
     * Vidro (LiquidGlass) nos cartões flutuantes. Desligado (Ajustes → Tela) ou no modo economia, os cartões
     * voltam ao fundo grafite. Cena, vídeo e barra de baixo nunca entram no vidro: a superfície de vídeo/3D
     * não pode ser hospedada pelo ComposeView da biblioteca.
     */
    fun applyGlass(cards: List<View>) {
        val on = prefs.getBoolean("liquidGlass", true) && !economy
        for (card in cards) {
            if (on) {
                card.background = null
                card.glassBackground(Glass.Regular, 24f)
            } else {
                card.glassBackground(null)
                card.setBackgroundResource(R.drawable.bg_card)
            }
        }
    }

    fun applyPrivacy() {
        if (prefs.getBoolean("screenPrivacy", false)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    fun hideSystemBars(root: View) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, root).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    /** Quem acabou de ligar a trava não é travado agora. */
    fun unlock() { unlocked = true }

    /** Trava opcional ao abrir. Sem biometria/senha no aparelho, não trava ninguém fora. */
    fun maybeLock() {
        if (unlocked || !prefs.getBoolean("biometricLock", false)) return
        val authenticators = if (Build.VERSION.SDK_INT >= 30) {
            BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_WEAK
        }
        if (BiometricManager.from(a).canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) return
        val prompt = BiometricPrompt(
            a, ContextCompat.getMainExecutor(a),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { unlocked = true }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { if (!unlocked) a.finish() }
            },
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("DashLive")
            .setSubtitle("Confirme para abrir")
            .setAllowedAuthenticators(authenticators)
            .apply { if (Build.VERSION.SDK_INT < 30) setNegativeButtonText("Cancelar") }
            .build()
        runCatching { prompt.authenticate(info) }
    }
}
