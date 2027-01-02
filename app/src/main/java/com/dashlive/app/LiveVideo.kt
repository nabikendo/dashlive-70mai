package com.dashlive.app

import android.Manifest
import android.app.Activity
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import android.view.View
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import com.dashlive.app.databinding.ActivityMainBinding

/**
 * O vídeo ao vivo na tela grande. O player nativo (H.264 + MediaCodec, pouco atraso) é o principal e o
 * ExoPlayer a reserva: enquanto nenhum dos dois mostrou imagem, alterna entre eles a cada falha; depois fica
 * no que funcionou. Se cair, tenta de novo a cada 3 s até [stop].
 */
internal class LiveVideo(
    private val a: Activity,
    private val b: ActivityMainBinding,
    private val prefs: SharedPreferences,
    private val handler: Handler,
    private val source: CameraSource,
    private val lens: LensControl,
    private val second: SecondVideo,
    /** Dá para abrir o vídeo agora (app na frente e, com a A200, no Wi-Fi dela)? */
    private val allowed: () -> Boolean,
    /** Nome do que está na tela grande. */
    private val name: () -> String,
    private val onState: (State, title: String, subtitle: String) -> Unit,
    /** O tamanho do vídeo ficou conhecido ou mudou. */
    private val onSize: (w: Int, h: Int) -> Unit,
) {
    enum class State { CONNECTING, LIVE, ERROR }

    /** Tamanho da imagem em pé; 0 = ainda sem vídeo. */
    var width = 0; private set
    var height = 0; private set
    /** A imagem na tela é de agora (e não a última antes de o vídeo cair). */
    var live = false; private set
    /** Player nativo em uso: só dele dá para tirar quadros. */
    var native = prefs.getBoolean("native", true); private set
    /** Preenche a tela, cortando as bordas, em vez de deixar faixas pretas. */
    var cover = false
        set(on) { field = on; fit() }

    private var proven = false
    /** Alterna UDP/TCP a cada falha do ExoPlayer, porque algumas câmeras só entregam por um deles. */
    private var autoTcp = false
    /** Muda a cada (re)início; descarta inícios atrasados que ainda esperavam a troca de lente. */
    private var generation = 0
    private var exo: ExoPlayer? = null
    private var player: NativePlayer? = null
    private var surface: Surface? = null
    private var phoneCam: PhoneCamera? = null
    /** Graus que a imagem da câmera do celular gira para ficar em pé (0, 90, 180, 270). */
    private var phoneTurn = 0
    private var frames = 0L
    private var framesSeen = 0L
    private var bmp: Bitmap? = null
    /** Os últimos segundos do vídeo da câmera; continuam aqui se o vídeo cair. */
    val recent = RecentVideo()

    val engineName: String
        get() = when {
            native -> "Nativo / TCP"
            source.forceTcp || autoTcp -> "ExoPlayer / TCP"
            else -> "ExoPlayer / UDP"
        }

    init {
        b.textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { if (native && player == null) start() }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = fit()
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) { frames++ }
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                stopNative()
                surface?.release()
                surface = null
                return true
            }
        }
        b.textureView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fit() }
    }

    /** Abre (ou reabre) o vídeo da fonte escolhida. */
    fun start() {
        handler.removeCallbacksAndMessages(RETRY)
        if (!allowed()) return
        release()
        lens.available = source.isA200
        val gen = ++generation // antes de tudo: um início que ainda esperava a câmera não pode abrir por cima deste
        if (source.phoneCam) { startPhone(); return }
        if (source.customUrl.isNotBlank()) { open(); return }
        // Garante a lente escolhida (o app oficial pode ter trocado) antes de abrir o vídeo
        onState(State.CONNECTING, "Conectando", "${name()} • ${source.address}")
        lens.start { if (gen == generation && allowed()) open() }
    }

    /** Começa se nada começou ainda (alguns aparelhos não avisam que o Wi-Fi está pronto). */
    fun startIfIdle() { if (exo == null && player == null && phoneCam == null) start() }

    fun stop() {
        generation++ // um início que ainda esperava a câmera não pode abrir o vídeo depois
        handler.removeCallbacksAndMessages(RETRY)
        release()
    }

    private fun open() {
        if (native) startNative() else startExo()
        second.startLater()
    }

    private fun release() {
        live = false
        second.stop()
        stopNative()
        phoneCam?.close()
        phoneCam = null
        b.playerView.player = null
        exo?.release()
        exo = null
    }

    private fun retry(msg: String) {
        live = false
        onState(State.ERROR, msg, "Tentando de novo em 3 s…")
        handler.postAtTime({ start() }, RETRY, SystemClock.uptimeMillis() + 3000)
    }

    /** Há imagem: este motor serve para esta câmera (fica salvo). */
    private fun worked() {
        proven = true
        live = true
        prefs.edit().putBoolean("native", native).apply()
        onState(State.LIVE, "Ao vivo", "${name()} • ${source.address}")
    }

    // ---------------------------------------------------------------- player nativo

    private fun startNative() {
        b.playerView.visibility = View.GONE
        b.textureView.visibility = View.VISIBLE
        onState(State.CONNECTING, "Conectando", "${source.url}  (nativo)")
        val st = b.textureView.surfaceTexture
        if (!b.textureView.isAvailable || st == null) return // o listener reinicia quando ficar pronto
        lateinit var p: NativePlayer
        fun ifCurrent(act: () -> Unit) = a.runOnUiThread { if (player === p) act() }
        p = NativePlayer(
            surface ?: Surface(st).also { surface = it }, source.url,
            onSize = { w, h -> ifCurrent { resize(w, h) } },
            onLive = { ifCurrent { worked() } },
            onError = { msg ->
                ifCurrent {
                    stopNative()
                    if (!proven) native = false
                    if (second.enabled && second.mainDropped()) { start(); return@ifCurrent }
                    retry("Sem sinal da câmera: $msg")
                }
            },
            recent = recent,
        )
        player = p
        p.start()
    }

    private fun stopNative() {
        player?.stop()
        player = null
    }

    // ---------------------------------------------------------------- ExoPlayer (reserva)

    @OptIn(UnstableApi::class)
    private fun startExo() {
        b.textureView.visibility = View.GONE
        b.playerView.visibility = View.VISIBLE
        val tcp = source.forceTcp || autoTcp
        onState(State.CONNECTING, "Conectando", source.url + if (tcp) "  (TCP)" else "  (UDP)")
        // Buffers curtos = menos atraso no ao vivo
        val load = DefaultLoadControl.Builder().setBufferDurationsMs(500, 2000, 250, 250).build()
        val p = ExoPlayer.Builder(a).setLoadControl(load).build()
        p.setMediaSource(
            RtspMediaSource.Factory().setForceUseRtpTcp(tcp).setTimeoutMs(8000).createMediaSource(MediaItem.fromUri(source.url))
        )
        p.playWhenReady = true
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_BUFFERING -> { live = false; onState(State.CONNECTING, "Carregando", source.url) }
                    Player.STATE_READY -> worked()
                    Player.STATE_ENDED -> retry("Transmissão encerrada")
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                autoTcp = !autoTcp
                if (!proven) native = true
                val why = (error.cause?.message ?: error.message).orEmpty().take(110)
                retry("Sem sinal da câmera (${error.errorCodeName})\n$why")
            }
        })
        p.prepare()
        b.playerView.player = p
        exo = p
    }

    // ---------------------------------------------------------------- câmera do celular (teste)

    /**
     * O vídeo da traseira do aparelho vai para o mesmo TextureView da A200, então a detecção, os avisos e a
     * Estrada rodam como no carro.
     */
    private fun startPhone() {
        native = true // é do TextureView que saem os quadros
        if (a.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST)
            return
        }
        // o TextureView começa escondido: sem ficar visível, a superfície não existe
        b.playerView.visibility = View.GONE
        b.textureView.visibility = View.VISIBLE
        val st = b.textureView.surfaceTexture
        if (!b.textureView.isAvailable || st == null) return // o listener reinicia quando ficar pronto
        live = true
        onState(State.LIVE, "Câmera do celular (teste)", "traseira do aparelho")
        @Suppress("DEPRECATION")
        val displayDeg = a.windowManager.defaultDisplay.rotation * 90
        phoneCam = PhoneCamera(
            a, st, displayDeg,
            onRotation = { deg -> a.runOnUiThread { phoneTurn = deg; fit() } },
            rotOverride = a.intent.getIntExtra("phoneRot", -1).takeIf { it >= 0 },
            // tamanho "de pé": troca largura e altura quando a imagem está girada 90°
            onSize = { w, h -> a.runOnUiThread { if (phoneTurn % 180 == 90) resize(h, w) else resize(w, h) } },
            onError = { msg -> a.runOnUiThread { live = false; onState(State.ERROR, "Câmera do celular", msg) } },
        ).also { it.start() }
    }

    // ---------------------------------------------------------------- imagem

    private fun resize(w: Int, h: Int) {
        width = w; height = h
        onSize(w, h)
        fit()
    }

    /** Mantém a proporção do vídeo: cabe inteiro na tela ou, com [cover], preenche (a mesma regra do RoadView). */
    private fun fit() = fit(b.textureView, width, height, cover || source.phoneCam, if (source.phoneCam) phoneTurn else 0)

    /**
     * O quadro de agora, inteiro e em pé, com [w] px de largura; null = não há imagem nova. O mesmo Bitmap é
     * usado de novo na chamada seguinte.
     */
    fun frame(w: Int): Bitmap? {
        val raw = grab(w, bmp) ?: return null
        bmp = raw
        // vídeo travado: olhar de novo a mesma imagem faria o que está nela parecer parado na frente do carro
        if (frames == framesSeen) return null
        framesSeen = frames
        return upright(raw)
    }

    /** A imagem de agora no tamanho do vídeo, num Bitmap só dela; null = não há imagem. */
    fun photo(): Bitmap? = grab(if (turned) height else width, null)?.let(::upright)

    /** A câmera do celular entrega na proporção do sensor: girada 90°, a proporção "de pé" é a inversa. */
    private val turned get() = source.phoneCam && phoneTurn % 180 == 90

    private fun upright(raw: Bitmap) = if (!source.phoneCam || phoneTurn == 0) raw
    else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(phoneTurn.toFloat()) }, true)

    private fun grab(w: Int, reuse: Bitmap?): Bitmap? {
        val tv = b.textureView
        if (!live || !native || !tv.isAvailable || tv.width == 0 || tv.height == 0 || width <= 0 || height <= 0) return null
        // getBitmap() ignora a matriz de encaixe (setTransform): devolve o quadro inteiro da câmera esticado
        // no tamanho pedido. Pedindo na proporção do vídeo, sai o quadro certo, sem recorte.
        val rawW = if (turned) height else width
        val rawH = if (turned) width else height
        val h = (w.toFloat() * rawH / rawW).toInt().coerceAtLeast(2)
        val raw = reuse?.takeIf { it.width == w && it.height == h } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        return if (runCatching { tv.getBitmap(raw) }.isSuccess) raw else null
    }

    /** Distância focal em larguras da imagem; 0 = a da A200 (ou o celular não informa). */
    val focal: Float get() = if (source.phoneCam) phoneCam?.focal ?: 0f else 0f

    companion object {
        const val REQUEST = 44
        private val RETRY = Any()

        /** Encaixa um vídeo de [srcW]×[srcH] na tela sem deformar, girado [turn] graus. */
        fun fit(v: TextureView, srcW: Int, srcH: Int, cover: Boolean = false, turn: Int = 0) {
            if (srcW <= 0 || srcH <= 0 || v.width == 0 || v.height == 0) return
            val vw = v.width.toFloat(); val vh = v.height.toFloat()
            val scale = RoadView.videoScale(srcW, srcH, vw, vh, cover)
            v.setTransform(Matrix().apply {
                setScale(srcW * scale / vw, srcH * scale / vh, vw / 2, vh / 2)
                if (turn != 0) postRotate(turn.toFloat(), vw / 2, vh / 2)
            })
        }
    }
}
