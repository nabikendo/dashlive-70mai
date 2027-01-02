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
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Build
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
        if (on && !listening) ContextCompat.registerReceiver(a, saver, IntentFilter(SAVE), ContextCompat.RECEIVER_NOT_EXPORTED)
        if (!on && listening) a.unregisterReceiver(saver)
        listening = on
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
        return PictureInPictureParams.Builder()
            .setAspectRatio(Rational((ratio * 1000).toInt(), 1000))
            .setSourceRectHint(videoArea(ratio))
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
    }
}
