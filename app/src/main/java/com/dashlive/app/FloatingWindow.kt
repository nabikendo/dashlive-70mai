package com.dashlive.app

import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Point
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.util.Log
import android.util.Rational
import android.view.View
import androidx.core.content.ContextCompat

/**
 * Janela flutuante: a câmera, pequena, por cima do Waze, do Maps ou de outro app. É a mesma tela encolhida (o
 * Android não passa pelo onStop), então o vídeo, os avisos com som e a gravação da viagem continuam.
 */
internal class FloatingWindow(
    private val a: Activity,
    private val prefs: SharedPreferences,
    /** Onde o vídeo aparece. */
    private val stage: View,
    private val handler: Handler,
    /** Largura e altura do vídeo; 0 = ainda não se sabe. */
    private val size: () -> Pair<Int, Int>,
    private val toast: (String) -> Unit,
    private val onSave: () -> Unit,
) {
    val supported: Boolean = a.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    /** Há vídeo ao vivo: sem ele a janela não abre sozinha. */
    var live = false
        set(on) { field = on; update() }

    private val saver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onSave()
    }
    private var listening = false

    /** Onde a janela está e o tamanho da tela de agora. */
    internal var place: () -> Pair<Rect, Rect> = ::where
    private val look = Runnable(::checkPlace)
    private var looks = 0
    /** Um milésimo a mais na proporção: 0 ou 1. */
    private var nudge = 0
    private var hint = Rect()

    init {
        stage.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB -> if (l != oldL || t != oldT || r != oldR || b != oldB) update() }
    }

    fun open() {
        // false ou exceção: a pessoa desligou a permissão da janela para o app, ou o aparelho não deixa agora
        val opened = supported && runCatching { a.enterPictureInPictureMode(params()) }.getOrDefault(false)
        if (!opened) toast("O Android não abriu a janela. Veja se ela está permitida: Configurações → Apps → DashLive → Picture-in-picture.")
    }

    /** O app virou janela ou voltou à tela inteira. */
    fun onChanged(on: Boolean) {
        if (on && !listening) {
            ContextCompat.registerReceiver(a, saver, IntentFilter(SAVE), ContextCompat.RECEIVER_NOT_EXPORTED)
            looks = 0
            handler.postDelayed(look, LOOK_MS)
        }
        if (!on && listening) {
            a.unregisterReceiver(saver)
            handler.removeCallbacks(look)
            nudge = 0
        }
        listening = on
    }

    /**
     * Confere onde a janela foi parar: o Android ainda a move um pouco depois de avisar que ela abriu.
     *
     * O app fica sempre deitado. No Android 17, se atrás dele há uma tela transparente que fica em pé, a tela gira no
     * meio da abertura e a janela vai para o lugar que teria na tela deitada: fora da tela, onde ninguém a alcança.
     * O Android refaz a conta quando a proporção muda (um milésimo não se vê), mas aí a deixa encostada na borda, com
     * um pedaço à vista, e só o toque da pessoa a solta.
     */
    private fun checkPlace() {
        if (!a.isInPictureInPictureMode) return
        val (window, screen) = place()
        val out = hidden(window, screen)
        if (out > 0.5f) Log.i("DashLive", "janela com ${(out * 100).toInt()}% fora da tela: $window em $screen")
        if (++looks == LOOKS) {
            if (out > 0.5f) toast("A janela ficou encostada na borda da tela. Toque nela para puxar.")
            return
        }
        if (out > 0.95f) {
            nudge = 1 - nudge
            runCatching { a.setPictureInPictureParams(params()) }
        }
        handler.postDelayed(look, LOOK_MS)
    }

    private fun where(): Pair<Rect, Rect> {
        val view = a.window.decorView
        val at = IntArray(2).also(view::getLocationOnScreen)
        val screen = if (Build.VERSION.SDK_INT >= 30) a.windowManager.maximumWindowMetrics.bounds else {
            @Suppress("DEPRECATION") Point().also { a.windowManager.defaultDisplay.getRealSize(it) }.let { Rect(0, 0, it.x, it.y) }
        }
        return Rect(at[0], at[1], at[0] + view.width, at[1] + view.height) to screen
    }

    fun close() = onChanged(false)

    /** Deixa o Android avisado do que fazer se a pessoa sair do app agora. */
    fun update() {
        if (supported && !a.isInPictureInPictureMode) runCatching { a.setPictureInPictureParams(params()) }
    }

    private fun params(): PictureInPictureParams {
        val (w, h) = size().takeIf { it.first > 0 && it.second > 0 } ?: (16 to 9)
        // o Android só aceita proporções entre 1:2,39 e 2,39:1
        val ratio = (w.toFloat() / h).coerceIn(0.42f, 2.38f)
        // já na janela, vale o pedaço da tela inteira de onde ela saiu: é para lá que ela volta
        if (!a.isInPictureInPictureMode) hint = videoArea(ratio)
        return PictureInPictureParams.Builder()
            .setAspectRatio(Rational((ratio * 1000).toInt() + nudge, 1000))
            .setSourceRectHint(hint)
            .setActions(listOf(saveAction()))
            .apply { if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(live && prefs.getBoolean(ON_LEAVE, false)) }
            .build()
    }

    /** O pedaço da tela que vira a janela, para ela encolher a partir do vídeo. */
    private fun videoArea(ratio: Float): Rect {
        val r = Rect()
        stage.getGlobalVisibleRect(r)
        val w = minOf(r.width(), (r.height() * ratio).toInt())
        val h = minOf(r.height(), (r.width() / ratio).toInt())
        return Rect(r.centerX() - w / 2, r.centerY() - h / 2, r.centerX() + w / 2, r.centerY() + h / 2)
    }

    /** O botão que aparece ao tocar na janela. */
    private fun saveAction() = RemoteAction(
        Icon.createWithResource(a, R.drawable.ic_clip), "Salvar 30 s", "Salvar os últimos 30 segundos na galeria",
        PendingIntent.getBroadcast(a, 0, Intent(SAVE).setPackage(a.packageName), PendingIntent.FLAG_IMMUTABLE),
    )

    companion object {
        /** Ajuste: abrir a janela sozinha ao sair do app (Android 12+). */
        const val ON_LEAVE = "pipOnLeave"
        private const val SAVE = "com.dashlive.app.SAVE_CLIP"
        private const val LOOK_MS = 800L
        private const val LOOKS = 3

        /** Quanto da janela ninguém vê: 0 = está toda na tela, 1 = está toda fora. */
        internal fun hidden(window: Rect, screen: Rect): Float {
            if (window.isEmpty || screen.isEmpty) return 0f
            val seen = Rect(window)
            val area = if (seen.intersect(screen)) seen.width() * seen.height() else 0
            return 1f - area.toFloat() / (window.width() * window.height())
        }
    }
}
