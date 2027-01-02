package com.dashlive.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.content.Intent
import android.content.res.Configuration
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import com.dashlive.app.adas.AdasConfig
import com.dashlive.app.adas.AdasState
import com.dashlive.app.databinding.ActivityMainBinding
import java.io.File

/**
 * Vídeo ao vivo da 70mai A200 (DR2210, chip HiSilicon).
 * Endereço achado no app oficial: rtsp://192.168.0.1:554/livestream/12
 * (12 = canal principal; 13 = segundo canal).
 */
@UnstableApi
class MainActivity : AppCompatActivity() {

    private enum class State { CONNECTING, LIVE, ERROR }

    private lateinit var b: ActivityMainBinding
    // criados no onCreate (nunca em inicializador de campo: prefs/contexto ainda não existem)
    internal lateinit var look: ScreenLook
    internal lateinit var info: InfoDialogs
    private lateinit var settings: SettingsDialog
    private lateinit var updates: UpdateCard
    /** Carro pelo OBD2. */
    internal lateinit var car: CarPanel
    private var player: ExoPlayer? = null
    internal val prefs by lazy { getSharedPreferences("dashlive", Context.MODE_PRIVATE) }
    private val cm by lazy { getSystemService(ConnectivityManager::class.java) }
    private val handler = Handler(Looper.getMainLooper())
    private var wifiCallback: ConnectivityManager.NetworkCallback? = null
    private var wifiNetwork: Network? = null
    private var fullscreen = false
    /** Em tela cheia, o "voltar" do sistema sai da tela cheia em vez de fechar o app. */
    private val exitFullscreenOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = setFullscreen(false)
    }
    /** Algum vídeo chegou desde o último (re)início? Separa "câmera ocupada" de "câmera fora do ar". */
    private var sawVideo = false
    /** O tablet está num Wi-Fi que não é a câmera (ex.: o de casa quando a câmera desliga). */
    private var offCameraWifi = false
    /** Muda a cada (re)início; descarta inícios atrasados que ainda esperavam a troca de lente. */
    private var playGen = 0
    /** Quedas da câmera principal com a segunda ligada (horários), para detectar câmera de um vídeo só. */
    private val dualDrops = ArrayDeque<Long>()
    /** Alterna UDP/TCP a cada falha, porque algumas câmeras só entregam por um deles. */
    private var autoTcp = false

    // Player nativo (H.264 + MediaCodec) é o principal; ExoPlayer fica como reserva.
    // Enquanto nenhum dos dois mostrou imagem, alterna entre eles a cada falha.
    private var useNative = true // o valor salvo é lido no onCreate
    private var engineProven = false
    private var nativePlayer: NativePlayer? = null
    private var nativeSurface: Surface? = null
    private var videoW = 0
    private var videoH = 0
    /** Câmera do celular no lugar da A200 (só build de teste, `--ez phoneCam true`). */
    private var phoneCam: PhoneCamera? = null
    private var phoneCamMode = false
    /** Graus que a imagem da câmera do celular gira para ficar em pé (0, 90, 180, 270). */
    private var phoneRot = 0
    /** Contador para reduzir a detecção quando o aparelho esquenta. */
    private var thermalTick = 0
    /** Modo economia: detecta em metade dos quadros. */
    private var economyTick = 0

    // Câmera da direita (a outra do par frontal/traseira), sempre pelo player nativo
    private var rearPlayer: NativePlayer? = null
    private var rearSurface: Surface? = null
    private var rearW = 0
    private var rearH = 0

    // Simulação da estrada (detecção de objetos no vídeo da frente)
    private var roadMode = false
    // Criados no onCreate (nunca em inicializador de campo: prefs/contexto ainda não existem).
    internal lateinit var adasConfig: AdasConfig
    /** Detector, objetos acompanhados e avisos de colisão/faixa. */
    internal lateinit var vision: RoadVision
    private val adasOn: Boolean get() = ::adasConfig.isInitialized && adasConfig.anyOn
    /** Velocidade do seu carro para os avisos (OBD tem prioridade; GPS quando o OBD não está fresco). */
    @Volatile private var egoKmh: Float? = null
    @Volatile private var egoAt = 0L
    internal fun egoSpeed(): Float? = egoKmh?.takeIf { SystemClock.elapsedRealtime() - egoAt < 3000 }
    /** Quadro do vídeo para o detector, usado de novo a cada passada. */
    private var frameBmp: Bitmap? = null
    private val detectTick = object : Runnable {
        override fun run() {
            // roda com a Estrada aberta OU com o ADAS ligado (aí só detecção + som, sem desenho)
            if (!roadMode && !adasOn) return
            if (roadMode) {
                if (SystemClock.elapsedRealtime() - dayCheckedAt > 60_000) updateDay()
                // rua + limite de velocidade (aviso quando passa do limite); anda no mapa aqui também, e não
                // só na cena 3D: no estilo "sobre o vídeo" o 3D está parado e o limite ficava velho
                val speed = b.roadView.speedKmh
                roadMap.advance(speed)
                val street = roadMap.route.info
                val limit = street?.limitKmh
                val hot = if (thermalLevel() >= 3) "aparelho quente, detecção reduzida • " else ""
                // ordem de importância (o fim é cortado com "…" se não couber): avisos, o que vem à frente, a rua
                val base = listOfNotNull(
                    hot.removeSuffix(" • ").takeIf { it.isNotBlank() },
                    if (vision.stopAhead) "PARE à frente" else null,
                    street?.aheadText,
                    street?.streetText ?: roadMap.status,
                ).joinToString(" • ")
                // avisos sonoros: passou do limite (um bipe) e radar que se aproxima (dois bipes)
                val nowMs = SystemClock.elapsedRealtime()
                if (speedAlarm.update(nowMs, speed, limit)) vision.adas.playSpeedAlert(radar = false)
                if (radarAlarm.update(street?.radarM)) vision.adas.playSpeedAlert(radar = true)
                b.roadView.mapStatus = when {
                    limit == null -> base
                    speed != null && speed > limit + 3 -> listOf("ACIMA DE $limit km/h", base).filter { it.isNotBlank() }.joinToString(" • ")
                    else -> listOf("limite $limit km/h", base).filter { it.isNotBlank() }.joinToString(" • ")
                }
                // teste: o carro "anda sozinho" pela rua do mapa; pede mais mapa quando sai da área
                if (roadDemo && routeSim == null && SystemClock.uptimeMillis() % 3000 < 90) roadMap.route.carLatLon()?.let { roadMap.feed(it.first, it.second) }
                // sem posição nova há 4 s (túnel, garagem): não mostra velocidade velha
                // (na rota de teste a velocidade vem da rota, não do GPS)
                if (gpsOn && !car.fresh && !fakeMap && !trips.replaying && SystemClock.elapsedRealtime() - lastFixAt > 4000) b.roadView.speedKmh = null
            }
            if (roadDemo) {
                val t = SystemClock.uptimeMillis() / 1000f
                if (roadMode) {
                    if (routeSim == null) b.roadView.speedKmh = 62f // com a rota, a velocidade vem da rota
                    // setas e faróis de mentira: esquerda 4 s, direita 4 s, nenhuma 4 s; farol alto a cada 12 s
                    val c = t % 12f
                    b.roadView.turnLeft = c < 4f
                    b.roadView.turnRight = c >= 4f && c < 8f
                    b.roadView.highBeam = t % 24f >= 12f
                    b.roadView.lowBeam = !b.roadView.highBeam
                }
                // os avisos recebem a mesma cena, a 62 km/h se não houver velocidade real
                vision.demo(DemoScene.objects(t), DemoScene.lanes(t), DemoScene.LENS, egoSpeed() ?: 62f)
            } else {
                grabAndDetect()
            }
            handler.postDelayed(this, 80)
        }
    }

    internal var ip: String
        get() = prefs.getString("ip", "")!!
        set(v) = prefs.edit().putString("ip", v).apply()
    /** Fonte de vídeo da tela grande e da direita (caminho RTSP na câmera). */
    private var mainPath: String
        get() = prefs.getString("mainPath", SOURCES[0].second)!!
        set(v) = prefs.edit().putString("mainPath", v).apply()
    private var rearPath: String
        get() = prefs.getString("rearPath", SOURCES[1].second)!!
        set(v) = prefs.edit().putString("rearPath", v).apply()
    /** Lente do vídeo ao vivo: frontal, traseira ou as duas se revezando (criado no onCreate). */
    internal lateinit var lens: LensControl
    /**
     * Segunda câmera ao lado: DESLIGADA de vez (23/11/2026). A A200 manda um vídeo por vez — com duas
     * sessões, uma fica sem imagem —, então a opção saiu dos Ajustes. O código do 2º vídeo fica parado.
     */
    private val dual = false

    internal var forceTcp: Boolean
        get() = prefs.getBoolean("tcp", false)
        set(v) = prefs.edit().putBoolean("tcp", v).apply()
    internal var customUrl: String
        get() = prefs.getString("custom", "")!!
        set(v) = prefs.edit().putString("custom", v).apply()

    /** IP digitado nos Ajustes; vazio = usa o gateway do Wi-Fi da câmera (automático). */
    private var detectedIp: String? = null
    private val camIp: String
        get() = ip.ifBlank { detectedIp ?: "192.168.0.1" }

    private val streamUrl: String
        get() = customUrl.ifBlank { "rtsp://$camIp:554$mainPath" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        look = ScreenLook(this, prefs)
        info = InfoDialogs(this, prefs, ::toast) { "Motor de vídeo: ${if (useNative) "nativo" else "ExoPlayer"}\nTela: ${look.offeredRates().joinToString("/") { "$it Hz" }}" }
        settings = SettingsDialog(this)
        info.installCrashLogger()
        useNative = prefs.getBoolean("native", true)
        look.applyPrivacy()
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        applyGlass()
        look.hideSystemBars(b.root)
        phone = resources.configuration.smallestScreenWidthDp < 600 ||
            (BuildConfig.DEBUG && intent.getBooleanExtra("phoneUi", false))
        applyCompactLayout()
        b.roadView.toggleLift = 112f * resources.displayMetrics.density // HUD acima da barra de baixo
        for (i in 0 until b.dock.childCount) (b.dock.getChildAt(i) as? LinearLayout)?.let { dockFeel(it) }
        for (i in 0 until b.sideActions.childCount) (b.sideActions.getChildAt(i) as? LinearLayout)?.let { dockFeel(it) }

        lens = LensControl(
            prefs, worker = java.util.concurrent.Executors.newSingleThreadExecutor(),
            command = { rear -> val ip = camIp; val net = wifiNetwork; { CameraApi.setLens(ip, rear, net) } },
            onSwitch = ::onLensSwitch,
        )
        b.btnChannel.setOnClickListener { pickCamera() }
        b.rearCard.setOnClickListener { pickSource(main = false) }
        b.rearTexture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                if (rearPlayer == null) startRear()
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = fitRear()
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                stopRear()
                rearSurface?.release()
                rearSurface = null
                return true
            }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
        b.rearTexture.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitRear() }
        b.btnReload.setOnClickListener { startPlayback() }
        onBackPressedDispatcher.addCallback(this, exitFullscreenOnBack)
        b.btnFullscreen.setOnClickListener { setFullscreen(true) }
        b.btnExitFs.setOnClickListener { setFullscreen(false) }
        b.playerView.setOnClickListener { if (fullscreen) setFullscreen(false) }
        b.textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                if (useNative && nativePlayer == null) startPlayback()
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = fitVideo()
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                stopNative()
                nativeSurface?.release()
                nativeSurface = null
                return true
            }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
        b.textureView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitVideo() }
        b.btnSettings.setOnClickListener { settings.show() }
        b.btnAuto.setOnClickListener { openAndroidAuto() }
        b.btnRoad.setOnClickListener { toggleRoad() }
        // segurar o botão Estrada: reproduz uma viagem gravada (ou para a reprodução)
        b.btnRoad.setOnLongClickListener { trips.show(); true }
        // câmera do celular: pelo teste (--ez phoneCam true) ou pelo menu Câmeras (guardado até trocar)
        phoneCamMode = (BuildConfig.DEBUG && intent.getBooleanExtra("phoneCam", false)) || prefs.getBoolean("phoneCamTest", false)
        if (phoneCamMode) useNative = true // o detector e o vídeo andam pelo caminho nativo
        roadDemo = BuildConfig.DEBUG && intent.getBooleanExtra("roadDemo", false)
        roadMap = RoadMap(
            load = { lat, lon -> OsmClient.load(this, cm, lat, lon) },
            post = { runOnUiThread(it) },
            nanos = { SystemClock.uptimeMillis() * 1_000_000L },
        )
        b.road3d.route = roadMap.route
        trips = Trips(this, handler, onPoint = ::onReplayPoint, onChanged = ::onReplayChanged, toast = ::toast)
        // teste da rua do mapa sem sair do lugar: --ef mapLat -23.56 --ef mapLon -46.65 --ef mapBearing 310
        fakeMap = roadDemo && intent.hasExtra("mapLat")
        if (fakeMap) {
            val la = intent.getFloatExtra("mapLat", 0f).toDouble()
            val lo = intent.getFloatExtra("mapLon", 0f).toDouble()
            roadMap.route.simulated = true
            roadMap.onLocation(la, lo, intent.getFloatExtra("mapBearing", 0f))
        }
        // rota de teste (só build de teste): anda pelo rota.geojson a 60 km/h, com o mapa baixado
        // adb push rota.geojson /sdcard/Android/data/com.dashlive.app.debug/files/rota.geojson
        if (roadDemo && intent.getBooleanExtra("routeDemo", false)) {
            routeSim = runCatching {
                RouteSim.fromGeoJson(File(getExternalFilesDir(null), "rota.geojson").readText())
            }.onFailure { toast("Rota não carregada: ${it.message}") }.getOrNull()
            if (routeSim != null) fakeMap = true
        }
        // câmera do celular (teste): abre no modo 2D com o vídeo, em tamanho grande
        b.roadView.style = if (phoneCamMode || prefs.getString("roadStyle", "scene") == "video") RoadView.Style.VIDEO else RoadView.Style.SCENE
        b.roadView.onStyleChange = { s ->
            prefs.edit().putString("roadStyle", if (s == RoadView.Style.VIDEO) "video" else "scene").apply()
            fitVideo()
            updateRoad3d()
        }
        b.road3d.source = b.roadView
        b.roadView.onDayButton = {
            val next = when (prefs.getString("roadDay", "auto")) { "auto" -> "day"; "day" -> "night"; else -> "auto" }
            prefs.edit().putString("roadDay", next).apply()
            updateDay()
        }
        b.road3d.onError = { msg ->
            road3dOk = false
            updateRoad3d()
            toast("A Estrada 3D não abriu neste aparelho ($msg). Usando a cena desenhada.")
        }
        b.btnDiag.setOnClickListener { runDiagnostics() }
        updates = UpdateCard(this, b, cm, phone = { phone }, toast = ::toast)
        adasConfig = AdasConfig(prefs)
        vision = RoadVision(this, adasConfig, onObjects = ::onObjects, onProblem = { if (roadMode) b.roadView.message = it })
        vision.adas.listener = { b.adasOverlay.show(it) }
        b.adasOverlay.distanceOf = b.roadView::distanceOf
        car = CarPanel(
            this, b, prefs, handler, ::toast,
            // carro ligado (o OBD conectou): abre a Estrada sozinha, se a opção estiver ligada
            onConnected = { if (prefs.getBoolean("autoRoad", true)) openRoad() },
            onSpeed = { kmh ->
                egoKmh = kmh; egoAt = SystemClock.elapsedRealtime()
                if (roadMode && !trips.replaying) b.roadView.speedKmh = kmh
            },
            onLights = ::onCarLights,
            onTurn = { on -> lens.onTurnSignal(on) },
        )
        refreshInfo()
        look.applyRefreshRate()
        handler.post { info.showLastCrash() }
        handler.post { look.maybeLock() }
        handler.post { info.onboardingOrNews() }
        // Layout novo: a cena ao redor do carro é a tela principal. Sem detecção
        // ela fica limpa (nada inventado); o vídeo grande está a um toque no
        // botão Estrada/Vídeo da barra de baixo.
        if (prefs.getBoolean("startRoad", true) && !phoneCamMode &&
            intent.action !in listOf("com.dashlive.app.OPEN_CAMERAS", "com.dashlive.app.OPEN_SETTINGS")
        ) toggleRoad()
        handler.post { handleShortcutIntent(intent) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShortcutIntent(intent)
    }

    /** Dobrável/janela redimensionada: o layout acompanha sem reiniciar o vídeo. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val nowPhone = newConfig.smallestScreenWidthDp < 600
        if (nowPhone != phone && !(BuildConfig.DEBUG && intent.getBooleanExtra("phoneUi", false))) {
            phone = nowPhone
            applyCompactLayout()
            fitVideo()
        }
        look.applyRefreshRate()
    }

    override fun onDestroy() {
        super.onDestroy()
        b.road3d.destroy()
        vision.close()
        lens.close()
        trips.close()
    }

    override fun onStart() {
        super.onStart()
        if (routeSim != null) {
            routeStartAt = SystemClock.elapsedRealtime()
            handler.removeCallbacks(routeTick)
            handler.post(routeTick)
        }
        visible = true
        restartDetect()
        syncGps()
        trips.onStart()
        updateRoad3d()
        car.start()
        bindToCameraWifi()
        if (prefs.getBoolean("autoUpdateCheck", true)) updates.checkOnOpen()
    }

    override fun onStop() {
        super.onStop()
        visible = false
        playGen++ // um início que ainda esperava a câmera não pode abrir o vídeo com o app fechado
        trips.onStop()
        handler.removeCallbacksAndMessages(null)
        lens.stop()
        releasePlayer()
        syncGps()
        car.stop()
        b.road3d.stop()
        roadMap.route.pause() // na volta, rua e limite só valem com uma posição nova
        wifiCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        wifiCallback = null
        cm.bindProcessToNetwork(null)
    }

    // ---------------------------------------------------------------- vídeo

    /**
     * O Wi-Fi da câmera não tem internet; sem isto o Android pode mandar o
     * tráfego por outra rede e o vídeo nunca abre.
     */
    private fun bindToCameraWifi() {
        setState(State.CONNECTING, "Procurando a câmera", "Conecte o aparelho ao Wi-Fi 70mai Dash Cam A200-…")
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                // O pedido casa com QUALQUER Wi-Fi (inclusive o de casa, quando a câmera desliga):
                // confirma que é a câmera antes de usar o gateway como endereço dela.
                Thread {
                    val gw = gatewayOf(network)
                    val manual = ip.isNotBlank() || customUrl.isNotBlank()
                    val isCam = manual || (gw != null && CameraApi.isCamera(network, gw))
                    handler.post { if (isCam) onCameraWifi(network, gw) else onOtherWifi(network) }
                }.start()
            }

            override fun onLost(network: Network) {
                if (network == wifiNetwork) {
                    wifiNetwork = null
                    cm.bindProcessToNetwork(null)
                    handler.post {
                        handler.removeCallbacksAndMessages(RETRY)
                        lens.available = false
                        lens.stop()
                        releasePlayer()
                        setState(
                            State.ERROR, "Câmera desconectada",
                            "Conecte o aparelho ao Wi-Fi 70mai Dash Cam A200-…"
                        )
                    }
                }
            }
        }
        wifiCallback = cb
        cm.requestNetwork(request, cb)
        // Alguns aparelhos não chamam onAvailable: tenta mesmo assim depois de 4 s
        handler.postDelayed({ if (player == null && nativePlayer == null) startPlayback() }, 4000)
    }

    private fun onCameraWifi(network: Network, gateway: String?) {
        offCameraWifi = false
        b.statusCard.setOnClickListener(null)
        if (roadMode && !roadDemo) b.roadView.message = "Procurando veículos."
        b.overlay.setOnClickListener(null)
        b.overlay.isClickable = false
        wifiNetwork = network
        cm.bindProcessToNetwork(network)
        detectedIp = gateway
        refreshInfo()
        startPlayback()
    }

    /** Wi-Fi que não é a câmera: não adianta tentar o vídeo (antes ficava batendo no roteador de casa). */
    private fun onOtherWifi(network: Network) {
        if (phoneCamMode) return // teste com a câmera do celular: não há Wi-Fi da câmera a procurar
        if (wifiNetwork != null && wifiNetwork != network) return // a câmera continua conectada
        offCameraWifi = true
        if (roadMode && !roadDemo) b.roadView.message = null
        playGen++ // descarta inícios que ainda esperavam a troca de lente
        wifiNetwork = null
        cm.bindProcessToNetwork(null)
        handler.removeCallbacksAndMessages(RETRY)
        lens.available = false // nesta rede 192.168.0.1 pode ser outro aparelho
        lens.stop()
        releasePlayer()
        setState(
            State.ERROR, "Fora do Wi-Fi da câmera",
            "O aparelho está em outra rede Wi-Fi (o Android prefere a que tem internet). " +
                "Toque aqui para escolher o Wi-Fi 70mai Dash Cam A200-…"
        )
        // Toque no aviso abre o painel de Wi-Fi do Android por cima do app
        b.overlay.setOnClickListener { openWifiPanel() }
        b.statusCard.setOnClickListener { openWifiPanel() }
    }

    private fun openWifiPanel() {
        val panel = if (Build.VERSION.SDK_INT >= 29) android.provider.Settings.Panel.ACTION_WIFI
        else android.provider.Settings.ACTION_WIFI_SETTINGS
        runCatching { startActivity(android.content.Intent(panel)) }
    }

    /** A câmera é o roteador da própria rede Wi-Fi: seu IP é o gateway. */
    private fun gatewayOf(n: Network): String? {
        val lp = cm.getLinkProperties(n) ?: return null
        lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is java.net.Inet4Address }
            ?.gateway?.hostAddress?.let { if (it != "0.0.0.0") return it }
        if (Build.VERSION.SDK_INT >= 30) {
            lp.dhcpServerAddress?.hostAddress?.let { return it }
        }
        return null
    }

    private fun startPlayback() {
        handler.removeCallbacksAndMessages(RETRY)
        if (!visible) return
        if (offCameraWifi && !phoneCamMode) return // espera o Wi-Fi da câmera voltar (onAvailable)
        releasePlayer()
        lens.available = !phoneCamMode && customUrl.isBlank()
        if (phoneCamMode) { startPhoneCam(); return }
        sawVideo = false
        val gen = ++playGen
        if (customUrl.isNotBlank()) { startStreams(); return }
        // Garante a lente escolhida (o app oficial pode ter trocado) antes de abrir o vídeo
        setState(State.CONNECTING, "Conectando", "${lensName()} • $camIp")
        lens.start { if (gen == playGen) startStreams() }
    }

    private fun startStreams() {
        if (offCameraWifi) return
        if (useNative) startNative() else startExo()
        // A segunda câmera entra um instante depois, para a principal abrir primeiro
        handler.postAtTime({ startRear() }, REAR, SystemClock.uptimeMillis() + 1200)
    }

    private fun swapCameras() {
        val m = mainPath
        mainPath = rearPath
        rearPath = m
        refreshInfo()
        startPlayback()
    }

    /** Botão Câmeras: frontal ou traseira (troca a lente na câmera); endereços RTSP ficam no "avançado". */
    internal fun pickCamera() {
        // getdvrstate diz se a traseira está ligada na câmera
        val rearOff = dvr?.rearConnected == false
        val items = arrayOf(
            "Câmera frontal",
            if (rearOff) "Câmera traseira (desconectada)" else "Câmera traseira",
            "Endereço de vídeo (avançado)",
            "Celular: câmera traseira (teste)",
            if (rearOff) "Alternar frontal e traseira (traseira desconectada)" else "Alternar frontal e traseira",
        )
        val cur = when {
            phoneCamMode -> 3
            lens.alternating -> 4
            customUrl.isNotBlank() -> -1
            lens.chosenRear -> 1
            else -> 0
        }
        AlertDialog.Builder(this)
            .setTitle("Câmera")
            .setSingleChoiceItems(items, cur) { d, which ->
                d.dismiss()
                if (which == 2) { pickSource(main = true); return@setSingleChoiceItems }
                if (rearOff && (which == 1 || which == 4)) { toast("A câmera traseira não está conectada na A200"); return@setSingleChoiceItems }
                if (which == 3) { usePhoneCam(); return@setSingleChoiceItems }
                if (which == 4) { pickAltInterval(); return@setSingleChoiceItems }
                // sai da câmera do celular, se estava nela
                if (phoneCamMode) { phoneCamMode = false; prefs.edit().putBoolean("phoneCamTest", false).apply() }
                lens.choose(rear = which == 1)
                customUrl = ""
                refreshInfo()
                startPlayback()
                if (roadMode) { roadMode = false; toggleRoad() } // reaplica a Estrada para a lente nova
                else restartDetect() // ADAS: só com a lente frontal
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    /** Intervalo da alternância entre frontal e traseira (sem reconectar: a troca leva ~0,4 s). */
    private fun pickAltInterval() {
        val secs = intArrayOf(3, 5, 10)
        val names = secs.map { "a cada $it s" }.toTypedArray()
        val cur = secs.indexOf(lens.altSeconds).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Alternar frontal e traseira")
            .setSingleChoiceItems(names, cur) { d, which ->
                d.dismiss()
                startAlternating(secs[which])
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Liga a alternância: a frente e a traseira se revezam na mesma transmissão, também com a Estrada. */
    private fun startAlternating(seconds: Int) {
        if (phoneCamMode || customUrl.isNotBlank()) { toast("Alternância só com a A200 (sem Endereço personalizado)"); return }
        lens.alternate(seconds)
        refreshInfo()
        startPlayback() // a transmissão começa na lente escolhida; depois a alternância segue
        if (adasOn) toast("Os avisos de colisão e de faixa só funcionam enquanto a frontal está na tela.")
    }

    /** A lente vai mudar: o que a outra viu não vale mais para os avisos. */
    private fun onLensSwitch() {
        if (roadDemo) return
        b.adasOverlay.show(AdasState.NONE)
        vision.reset()
    }

    /** Troca para a câmera traseira do celular (teste); a escolha fica salva até voltar para a A200. */
    private fun usePhoneCam() {
        phoneCamMode = true
        useNative = true // o detector e o vídeo andam pelo caminho nativo
        prefs.edit().putBoolean("phoneCamTest", true).apply()
        customUrl = ""
        refreshInfo()
        startPlayback()
        if (roadMode) { roadMode = false; toggleRoad() } // reaplica a Estrada para a fonte nova
        else restartDetect()
    }

    /** Último estado lido da câmera (`getdvrstate.cgi`); null = não sabe. */
    @Volatile private var dvr: CameraApi.DvrState? = null

    private val dvrTick = object : Runnable {
        override fun run() {
            if (phoneCamMode || customUrl.isNotBlank() || offCameraWifi) return
            val ip = camIp
            val stamp = lens.stamp()
            Thread {
                val st = CameraApi.dvrState(ip)
                runOnUiThread { applyDvr(st, stamp) }
            }.start()
            handler.postDelayed(this, 10_000L)
        }
    }

    /** Mostra se a câmera está gravando e confere a lente ([stamp] = [LensControl.stamp] antes de perguntar). */
    private fun applyDvr(st: CameraApi.DvrState?, stamp: Int = -1) {
        dvr = st
        b.liveText.text = when {
            st == null -> "AO VIVO"
            !st.recording -> "AO VIVO • SEM GRAVAR"
            else -> "AO VIVO • REC"
        }
        if (st == null) return
        // o app oficial (ou outro aparelho) pode ter trocado a lente: volta para a do DashLive
        lens.rearConnected = st.rearConnected
        lens.onCameraState(st.rearActive, stamp)
    }

    private fun lensName() = when {
        lens.alternating -> "Alternando frontal e traseira (a cada ${lens.altSeconds} s)"
        lens.chosenRear -> "Traseira"
        else -> "Frontal"
    }

    /** Nome da tela grande: a lente e, se não for o caminho padrão, o caminho RTSP. */
    private fun mainName() = when {
        customUrl.isNotBlank() -> "Endereço personalizado"
        mainPath == SOURCES[0].second -> lensName()
        else -> "${lensName()} • ${sourceName(mainPath)}"
    }

    /** Lista os caminhos RTSP da câmera (na A200 todos entregam a lente ativa). */
    private fun pickSource(main: Boolean) {
        val names = SOURCES.map { it.first }.toMutableList()
        if (dual) names += "Trocar a tela grande com a da direita"
        val cur = SOURCES.indexOfFirst { it.second == (if (main) mainPath else rearPath) }
        AlertDialog.Builder(this)
            .setTitle(if (main) "Câmera da tela grande" else "Câmera da direita")
            .setSingleChoiceItems(names.toTypedArray(), cur) { d, which ->
                d.dismiss()
                if (which >= SOURCES.size) { swapCameras(); return@setSingleChoiceItems }
                if (main) mainPath = SOURCES[which].second else rearPath = SOURCES[which].second
                customUrl = ""
                refreshInfo()
                startPlayback()
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun startRear() {
        handler.removeCallbacksAndMessages(REAR)
        stopRear()
        b.rearCard.visibility = if (dual) View.VISIBLE else View.GONE
        if (!dual) return
        val st = b.rearTexture.surfaceTexture
        if (!b.rearTexture.isAvailable || st == null) return // o listener reinicia quando ficar pronto
        b.rearOverlay.visibility = View.VISIBLE
        b.rearOverlay.text = "Conectando…"
        val surface = rearSurface ?: Surface(st).also { rearSurface = it }
        val p = NativePlayer(
            surface, "rtsp://$camIp:554$rearPath",
            onSize = { w, h -> runOnUiThread { rearW = w; rearH = h; fitRear() } },
            onLive = { runOnUiThread { sawVideo = true; b.rearOverlay.visibility = View.GONE } },
            onError = { msg ->
                runOnUiThread {
                    stopRear()
                    b.rearOverlay.visibility = View.VISIBLE
                    b.rearOverlay.text = "Sem sinal desta câmera\n$msg"
                    handler.postAtTime({ startRear() }, REAR, SystemClock.uptimeMillis() + 5000)
                }
            },
        )
        rearPlayer = p
        p.start()
    }

    private fun stopRear() {
        rearPlayer?.stop()
        rearPlayer = null
    }

    private fun startNative() {
        b.playerView.visibility = View.GONE
        b.textureView.visibility = View.VISIBLE
        refreshInfo()
        setState(State.CONNECTING, "Conectando", "$streamUrl  (nativo)")
        val st = b.textureView.surfaceTexture
        if (!b.textureView.isAvailable || st == null) return // o listener reinicia quando ficar pronto
        val surface = nativeSurface ?: Surface(st).also { nativeSurface = it }
        val p = NativePlayer(
            surface, streamUrl,
            onSize = { w, h -> runOnUiThread { videoW = w; videoH = h; b.roadView.setVideoSize(w, h); b.adasOverlay.setVideoSize(w, h); fitVideo() } },
            onLive = {
                runOnUiThread {
                    sawVideo = true
                    markWorked()
                    setState(State.LIVE, "Ao vivo", "${mainName()} • $camIp")
                }
            },
            onError = { msg -> runOnUiThread { onNativeFailed(msg) } },
        )
        nativePlayer = p
        p.start()
    }

    private fun onNativeFailed(msg: String) {
        stopNative()
        if (!engineProven) useNative = false
        if (dual && singleStreamCamera()) return
        scheduleRetry("Sem sinal da câmera: $msg")
    }

    /**
     * A A200 entrega um vídeo por vez: com a segunda câmera ligada, a sessão dela derruba a da
     * principal (que fica sem dados) e as duas caem em revezamento para sempre. Se a principal cai
     * duas vezes em 1 minuto depois de algum vídeo ter chegado (ou seja, a câmera está lá), a
     * segunda câmera é desligada e a principal volta sozinha. Devolve true se desligou.
     */
    private fun singleStreamCamera(): Boolean {
        if (!sawVideo) return false
        val now = SystemClock.uptimeMillis()
        dualDrops.addLast(now)
        while (dualDrops.isNotEmpty() && now - dualDrops.first() > 60_000) dualDrops.removeFirst()
        if (dualDrops.size < 2) return false
        dualDrops.clear()
        startPlayback()
        return true
    }

    private fun stopNative() {
        nativePlayer?.stop()
        nativePlayer = null
    }

    /**
     * Câmera do celular (só build de teste, `--ez phoneCam true`): o vídeo da traseira do aparelho
     * vai para o mesmo TextureView da A200, então a detecção, o FCW e a Estrada rodam como no carro.
     */
    private fun startPhoneCam() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
            return
        }
        // o TextureView começa escondido: sem ficar visível, a superfície não existe
        b.playerView.visibility = View.GONE
        b.textureView.visibility = View.VISIBLE
        val st = b.textureView.surfaceTexture
        if (!b.textureView.isAvailable || st == null) return // o listener reinicia quando ficar pronto
        setState(State.LIVE, "Câmera do celular (teste)", "traseira do aparelho")
        sawVideo = true
        val displayDeg = windowManager.defaultDisplay.rotation * 90
        phoneCam = PhoneCamera(
            this, st, displayDeg,
            onRotation = { r -> runOnUiThread { phoneRot = r; fitVideo() } },
            rotOverride = intent.getIntExtra("phoneRot", -1).takeIf { it >= 0 },
            onSize = { w, h ->
                runOnUiThread {
                    // tamanho "de pé": troca largura e altura quando a imagem está girada 90°
                    val sw = phoneRot % 180 == 90
                    videoW = if (sw) h else w; videoH = if (sw) w else h
                    b.roadView.setVideoSize(videoW, videoH); b.adasOverlay.setVideoSize(videoW, videoH); fitVideo()
                }
            },
            onError = { msg -> runOnUiThread { toast(msg) } },
        ).also { it.start() }
    }

    /** Nome amigável da fonte de vídeo. */
    private fun sourceName(path: String) = SOURCES.firstOrNull { it.second == path }?.first ?: path

    private fun markWorked() {
        engineProven = true
        prefs.edit().putBoolean("native", useNative).apply()
    }

    /** Mantém a proporção do vídeo dentro do cartão (barras pretas se precisar). */
    /** Na Estrada "sobre o vídeo" o vídeo preenche o cartão (o RoadView usa a mesma regra). */
    private fun fitVideo() = fit(
        b.textureView, videoW, videoH,
        // câmera do celular: preenche a tela (corta as laterais) em vez de deixar faixas pretas
        cover = (roadMode && b.roadView.style == RoadView.Style.VIDEO) || phoneCamMode,
        rot = if (phoneCamMode) phoneRot else 0,
    )

    private fun fitRear() = fit(b.rearTexture, rearW, rearH)

    private fun fit(v: TextureView, srcW: Int, srcH: Int, cover: Boolean = false, rot: Int = 0) {
        if (srcW <= 0 || srcH <= 0 || v.width == 0 || v.height == 0) return
        val vw = v.width.toFloat()
        val vh = v.height.toFloat()
        val scale = RoadView.videoScale(srcW, srcH, vw, vh, cover)
        val m = Matrix()
        m.setScale(srcW * scale / vw, srcH * scale / vh, vw / 2, vh / 2)
        // câmera do celular girada (90°, 180° ou 270°): gira a imagem na tela para ficar em pé
        if (rot != 0) m.postRotate(rot.toFloat(), vw / 2, vh / 2)
        v.setTransform(m)
    }

    private fun startExo() {
        b.textureView.visibility = View.GONE
        b.playerView.visibility = View.VISIBLE
        refreshInfo()
        setState(State.CONNECTING, "Conectando", streamUrl + if (forceTcp || autoTcp) "  (TCP)" else "  (UDP)")

        // Buffers curtos = menos atraso no ao vivo
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(500, 2000, 250, 250)
            .build()

        val p = ExoPlayer.Builder(this).setLoadControl(loadControl).build()
        val source = RtspMediaSource.Factory()
            .setForceUseRtpTcp(forceTcp || autoTcp)
            .setTimeoutMs(8000)
            .createMediaSource(MediaItem.fromUri(streamUrl))

        p.setMediaSource(source)
        p.playWhenReady = true
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_BUFFERING -> setState(State.CONNECTING, "Carregando", streamUrl)
                    Player.STATE_READY -> { markWorked(); setState(State.LIVE, "Ao vivo", "${mainName()} • $camIp") }
                    Player.STATE_ENDED -> scheduleRetry("Transmissão encerrada")
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                autoTcp = !autoTcp
                if (!engineProven) useNative = true
                val why = (error.cause?.message ?: error.message).orEmpty().take(110)
                scheduleRetry("Sem sinal da câmera (${error.errorCodeName})\n$why")
            }
        })
        p.prepare()
        b.playerView.player = p
        player = p
    }

    private fun scheduleRetry(msg: String) {
        setState(State.ERROR, msg, "Tentando de novo em 3 s…")
        handler.postAtTime({ startPlayback() }, RETRY, SystemClock.uptimeMillis() + 3000)
    }

    private fun releasePlayer() {
        handler.removeCallbacksAndMessages(REAR)
        stopRear()
        stopNative()
        phoneCam?.close()
        phoneCam = null
        b.playerView.player = null
        player?.release()
        player = null
    }

    // ---------------------------------------------------------------- interface

    private fun setState(state: State, title: String, subtitle: String) {
        b.title.text = title
        b.subtitle.text = subtitle
        b.dot.setBackgroundResource(
            when (state) {
                State.LIVE -> R.drawable.bg_ok_dot
                State.CONNECTING -> R.drawable.bg_warn_dot
                State.ERROR -> R.drawable.bg_live_dot
            }
        )
        val live = state == State.LIVE
        b.livePill.visibility = if (live) View.VISIBLE else View.GONE
        // ao vivo com a A200: pergunta à câmera se está gravando e qual lente está ativa (a cada 10 s)
        handler.removeCallbacks(dvrTick)
        if (live && !phoneCamMode && customUrl.isBlank()) handler.post(dvrTick) else applyDvr(null)
        b.overlay.visibility = if (live || trips.replaying || (roadMode && !phone)) View.GONE else View.VISIBLE
        b.overlay.text = "$title\n$subtitle"
    }

    private fun refreshInfo() {
        b.mainLabel.text = mainName()
        b.rearLabel.text = sourceName(rearPath)
        b.valChannel.text = mainName()
    }

    /** Endereço, motor de vídeo e versão: ficam em Ajustes → Sobre (não poluem a tela principal). */
    internal fun aboutLines(): List<Pair<String, String>> = listOf(
        "Endereço" to (if (customUrl.isBlank()) camIp else "personalizado"),
        "Motor de vídeo" to when {
            useNative -> "Nativo / TCP"
            forceTcp || autoTcp -> "ExoPlayer / TCP"
            else -> "ExoPlayer / UDP"
        },
        "Versão do app" to "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
        "Pacote" to packageName,
        "Aparelho" to "${Build.MANUFACTURER} ${Build.MODEL} • Android ${Build.VERSION.RELEASE}",
        "Tela" to (look.offeredRates().takeIf { it.isNotEmpty() }
            ?.joinToString("/") { "$it Hz" } ?: "taxa única"),
        "Licença" to "MIT",
        "Código" to "github.com/${BuildConfig.UPDATE_REPO}",
    )

    private fun setFullscreen(on: Boolean) {
        fullscreen = on
        exitFullscreenOnBack.isEnabled = on
        val v = if (on) View.GONE else View.VISIBLE
        b.sidePanel.visibility = if (phone) View.GONE else v
        b.dock.visibility = v
        b.mainLabel.visibility = if (on || phone) View.GONE else View.VISIBLE
        b.btnExitFs.visibility = if (on) View.VISIBLE else View.GONE
        b.roadView.toggleLift = (if (on) 72f else 112f) * resources.displayMetrics.density
    }

    // ---------------------------------------------------------------- celular e navegação

    /**
     * Celular (tela menor que 600 dp, ex.: S24 FE): a cena/vídeo em tela cheia e a barra de baixo
     * só com ícones (Estrada/Vídeo, Câmeras, Reconectar, Tela cheia, Ajustes). Os cartões flutuantes
     * somem; OBD, diagnóstico, atualização e Android Auto ficam nos Ajustes → Outros. No tablet os
     * cartões de vidro flutuam à direita e a barra mostra os nomes. No build de teste dá para ver
     * o modo celular no tablet: `--ez phoneUi true`.
     */
    private var phone = false

    private fun applyCompactLayout() {
        val d = resources.displayMetrics.density
        // cartões flutuantes só no tablet; no celular a cena/vídeo manda na tela
        b.sidePanel.visibility = if (phone || fullscreen) View.GONE else View.VISIBLE
        b.mainLabel.visibility = if (phone || fullscreen) View.GONE else View.VISIBLE
        for (v in listOf(b.btnAuto, b.btnDiag, b.btnUpdate)) {
            v.visibility = if (phone) View.GONE else View.VISIBLE
        }
        // barra de baixo: no celular, botões só com ícone (o nome fica na
        // descrição de acessibilidade) e relógio menor, para caber na largura
        for (i in 0 until b.dock.childCount) {
            val btn = b.dock.getChildAt(i) as? LinearLayout ?: continue
            val lp = btn.layoutParams as LinearLayout.LayoutParams
            lp.width = ((if (btn == b.btnRoad && !phone) 152 else if (phone) 64 else 104) * d).toInt()
            btn.layoutParams = lp
            for (k in 0 until btn.childCount) {
                (btn.getChildAt(k) as? TextView)?.visibility = if (phone) View.GONE else View.VISIBLE
            }
        }
        b.clock.textSize = if (phone) 16f else 22f
        (b.dock.layoutParams as android.widget.FrameLayout.LayoutParams).apply {
            bottomMargin = ((if (phone) 8 else 16) * d).toInt()
        }
        b.dock.requestLayout()
    }

    /**
     * Toque nos botões da barra: vibração curta e o botão "afunda" um pouco enquanto pressionado
     * (resposta imediata, antes de a ação terminar).
     */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun dockFeel(v: View) {
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    view.animate().scaleX(0.92f).scaleY(0.92f).setDuration(70).start()
                    if (prefs.getBoolean("vibrateButtons", true)) {
                        view.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    }
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }
            false
        }
    }

    /** Mensagem de estado em cima da Estrada: pílula pequena embaixo, para não cobrir a cena. */
    private fun styleOverlay() {
        val d = resources.displayMetrics.density
        val lp = b.overlay.layoutParams as android.widget.FrameLayout.LayoutParams
        if (roadMode) {
            lp.gravity = android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL
            lp.bottomMargin = (128 * d).toInt() // acima da barra de baixo
            b.overlay.textSize = 13f
            b.overlay.maxLines = 2
            b.overlay.setBackgroundResource(R.drawable.bg_pill)
            b.overlay.setPadding((16 * d).toInt(), (8 * d).toInt(), (16 * d).toInt(), (8 * d).toInt())
        } else {
            lp.gravity = android.view.Gravity.CENTER
            lp.bottomMargin = 0
            b.overlay.textSize = 18f
            b.overlay.maxLines = Int.MAX_VALUE
            b.overlay.background = null
            b.overlay.setPadding(0, 0, 0, 0)
        }
        b.overlay.layoutParams = lp
    }

    /** Endereço da câmera digitado nos Ajustes: só reconecta o vídeo se mudou algo. */
    internal fun setCamera(newIp: String, newUrl: String, tcp: Boolean) {
        if (newIp == ip && newUrl == customUrl && tcp == forceTcp) return
        ip = newIp; customUrl = newUrl; forceTcp = tcp
        refreshInfo(); startPlayback()
    }

    internal fun resetCamera() {
        ip = ""; customUrl = ""; forceTcp = false; mainPath = SOURCES[0].second; rearPath = SOURCES[1].second
        refreshInfo(); startPlayback()
    }

    /** Os avisos mudaram nos Ajustes: GPS, detecção e câmera de ré acompanham. */
    internal fun onWarningsChanged() {
        lens.onAutoRearChanged()
        syncGps()
        restartDetect()
    }

    /** A aparência mudou nos Ajustes (ou num backup importado). */
    internal fun onLookChanged() {
        look.applyPrivacy()
        applyGlass()
        look.applyRefreshRate()
        applyBrightness()
    }

    internal fun checkForUpdate(manual: Boolean) = updates.check(manual)

    private fun applyGlass() = look.applyGlass(listOf(b.statusCard, b.infoCard, b.carCard, b.updateCard))

    private fun applyBrightness() = look.applyBrightness(nightRoad = roadMode && !b.road3d.day)

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        settings.onActivityResult(requestCode, resultCode, data)
    }

    /** Mapas offline (Ajustes → Mapas offline…). */
    internal fun showOfflineMaps() {
        OfflineMapsDialog(this, cm, position = {
            lastPosition.get() ?: if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                runCatching {
                    (lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER))
                        ?.let { it.latitude to it.longitude }
                }.getOrNull()
            } else null
        }, onChanged = {
            // a Estrada pede a rua de novo (agora do mapa guardado)
            roadMap.reload()
        }).show()
    }

    // ---------------------------------------------------------------- diagnóstico

    internal fun runDiagnostics() {
        toast("Testando a câmera… leva uns 20 segundos")
        val target = camIp
        Thread {
            val r = Diagnostics.run(target)
            runOnUiThread { showDiagnostics(r) }
        }.start()
    }

    private fun showDiagnostics(r: Diagnostics.Result) {
        val builder = AlertDialog.Builder(this)
            .setTitle("Diagnóstico da câmera")
            .setView(info.textView(r.report, 13f, mono = true))
            .setNegativeButton("Fechar", null)
            .setNeutralButton("Copiar / compartilhar") { _, _ -> info.shareDiagnostic(r.report) }
        r.workingUrl?.let { url ->
            builder.setPositiveButton("Usar e conectar") { _, _ ->
                customUrl = url
                refreshInfo(); startPlayback()
            }
        }
        builder.show()
    }

    /**
     * Android Auto no tablet é feito pelo app Open Headunit (projeto separado, licença AGPL).
     * O DashLive só o abre; sem ele instalado, mostra o caminho para baixar.
     */
    internal fun openAndroidAuto() {
        val intent = packageManager.getLaunchIntentForPackage(HEADUNIT_PKG)
        if (intent != null) {
            startActivity(intent)
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Android Auto no tablet")
            .setMessage(
                "O Android Auto roda pelo app Open Headunit, que ainda não está instalado.\n\n" +
                    "1. Baixe o .apk em github.com/andreknieriem/open-headunit (aba Releases) e instale.\n" +
                    "2. Instale o app Android Auto no celular e ligue o celular ao tablet por cabo USB.\n" +
                    "3. Volte aqui e toque em Android Auto: o DashLive abre o Open Headunit."
            )
            .setPositiveButton("Abrir página de download") { _, _ ->
                info.open("https://github.com/andreknieriem/open-headunit/releases/latest")
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    // ---------------------------------------------------------------- simulação da estrada

    internal fun openRoad() { if (!roadMode) toggleRoad() }

    private fun toggleRoad() {
        roadMode = !roadMode
        trips.recording = roadMode
        if (!roadMode) trips.stop()
        if (roadMode) updateDay() // define dia/noite já ao abrir (para o modo noturno)
        applyBrightness()
        if (!phone) b.overlay.visibility = if (roadMode || b.livePill.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        b.roadView.visibility = if (roadMode) View.VISIBLE else View.GONE
        b.adasOverlay.visibility = if (roadMode) View.VISIBLE else View.GONE
        b.lblRoad.text = if (roadMode) "Vídeo" else "Estrada"
        b.btnRoad.contentDescription =
            if (roadMode) "Vídeo ao vivo grande" else "Estrada: cena ao redor do carro"
        // botão destacado enquanto a Estrada está aberta (sabe-se onde está sem ler o rótulo)
        b.btnRoad.setBackgroundResource(if (roadMode) R.drawable.bg_rail_active else R.drawable.bg_press)
        styleOverlay()
        handler.removeCallbacks(detectTick)
        b.roadView.clear()
        fitVideo()
        updateRoad3d()
        if (roadMode) {
            vision.dumpNext = BuildConfig.DEBUG
            b.roadView.message = when {
                offCameraWifi && !roadDemo -> null // o aviso de Wi-Fi já está no vídeo
                useNative -> "Procurando veículos…"
                else -> "A simulação precisa do player nativo"
            }
        }
        syncGps()
        restartDetect()
    }

    /** Liga o laço de detecção com a Estrada aberta ou com o ADAS ligado; sem ADAS, limpa o aviso da tela. */
    private fun restartDetect() {
        handler.removeCallbacks(detectTick)
        if (roadMode || adasOn) handler.post(detectTick)
        if (!adasOn) {
            b.adasOverlay.show(AdasState.NONE)
            vision.reset()
        }
    }

    /** A Estrada 3D (Filament) abriu neste aparelho; se falhar, fica a cena desenhada em 2D. */
    private var road3dOk = true

    // ---------------------------------------------------------------- rua real (OpenStreetMap)

    /** Rua, limite e o que vem à frente (criado no onCreate). */
    private lateinit var roadMap: RoadMap
    /** Teste com posição de mentira (o GPS de verdade é ignorado). */
    private var fakeMap = false

    /** Estrada ligada no estilo "cena": mostra o 3D por baixo do painel do RoadView. */
    private fun updateRoad3d() {
        val on = road3dOk && roadMode && b.roadView.style == RoadView.Style.SCENE
        b.adasOverlay.overVideo = b.roadView.style == RoadView.Style.VIDEO
        b.road3d.visibility = if (on) View.VISIBLE else View.GONE
        b.roadView.scene3d = on
        if (on) { updateDay(); b.road3d.start() } else b.road3d.stop()
    }

    private var dayCheckedAt = 0L
    private val lastPosition by lazy { LastPosition(this) }
    /** O sol está alto de verdade (hora e lugar), seja qual for o botão dia/noite da cena. */
    @Volatile private var sunUp = true

    private fun updateDay() {
        dayCheckedAt = SystemClock.elapsedRealtime()
        val mode = prefs.getString("roadDay", "auto")
        sunUp = lastPosition.get()?.let { (lat, lon) -> Sun.isDay(lat, lon, System.currentTimeMillis()) }
            ?: (java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) in 6..17)
        val day = when (mode) { "day" -> true; "night" -> false; else -> sunUp }
        b.road3d.day = day
        applyBrightness()
        b.roadView.dayLabel = when (mode) {
            "day" -> "Dia ☀"
            "night" -> "Noite ☾"
            else -> if (day) "Auto ☀" else "Auto ☾"
        }
    }

    /**
     * Só no build de teste (`adb shell am start ... --ez roadDemo true`): objetos de mentira para
     * conferir o desenho da Estrada sem precisar de trânsito na frente da câmera.
     */
    private var roadDemo = false

    /** Rota de teste (`--ez routeDemo true`, com roadDemo): o carro anda pela rota do arquivo. */
    private var routeSim: RouteSim? = null
    private var routeStartAt = 0L
    private val routeTick = object : Runnable {
        override fun run() {
            val sim = routeSim ?: return
            val metres = (SystemClock.elapsedRealtime() - routeStartAt) / 1000.0 * RouteSim.SPEED_KMH / 3.6
            val p = sim.at(metres)
            roadMap.onLocation(p.lat, p.lon, p.bearing)
            egoKmh = RouteSim.SPEED_KMH.toFloat(); egoAt = SystemClock.elapsedRealtime()
            if (roadMode) b.roadView.speedKmh = RouteSim.SPEED_KMH.toFloat()
            handler.postDelayed(this, 500)
        }
    }

    // ---------------------------------------------------------------- velocidade (GPS do tablet)

    private val lm by lazy { getSystemService(LocationManager::class.java) }
    private var gpsOn = false
    private var lastFixAt = 0L
    private val gpsListener = object : LocationListener {
        override fun onLocationChanged(loc: Location) {
            lastFixAt = SystemClock.elapsedRealtime()
            lastPosition.save(loc.latitude, loc.longitude, lastFixAt)
            // rua real na Estrada 3D: posição (rumo só andando; parado o GPS inventa direção)
            val bearing = if (loc.hasBearing() && loc.speed > 1.5f) loc.bearing else null
            if (bearing != null) lastBearing = bearing
            if (!fakeMap) {
                roadMap.onLocation(loc.latitude, loc.longitude, bearing ?: lastBearing)
            }
            // velocidade limpa: parado (ou com erro maior que o valor) vira 0, sem bipe de limite à toa
            val accS = if (loc.hasSpeedAccuracy()) loc.speedAccuracyMetersPerSecond else null
            val accH = if (loc.hasAccuracy()) loc.accuracy else null
            val kmh = if (loc.hasSpeed()) GpsSpeed.kmh(loc.speed, accS, accH) else null
            trips.record(loc.latitude, loc.longitude, kmh, bearing)
            // com o OBD2 conectado, a velocidade do carro tem prioridade (mais precisa e sem atraso)
            if (kmh != null && !car.fresh && !fakeMap) {
                b.roadView.speedKmh = kmh
                egoKmh = kmh; egoAt = SystemClock.elapsedRealtime()
            }
        }
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) { b.roadView.speedKmh = null }
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    /** A tela está na frente (entre onStart e onStop)? */
    private var visible = false

    /**
     * Liga ou desliga o GPS conforme o que está em uso agora (Estrada ou ADAS). Chamar sempre que algo
     * disso mudar: assim ninguém esquece de religar. Na reprodução de uma viagem a posição vem dela.
     */
    private fun syncGps() {
        if (visible && (roadMode || adasOn) && !roadDemo && !trips.replaying) startSpeed() else stopSpeed()
    }

    /** Liga o GPS para mostrar a velocidade na Estrada (pede a permissão na primeira vez). */
    private fun startSpeed() {
        if (gpsOn) return
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                REQ_LOCATION,
            )
            return
        }
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, gpsListener, Looper.getMainLooper())
            gpsOn = true
        } catch (e: Exception) {
            android.util.Log.w("DashLive", "GPS indisponível: ${e.message}")
        }
    }

    private fun stopSpeed() {
        if (!gpsOn) return
        runCatching { lm.removeUpdates(gpsListener) }
        gpsOn = false
        b.roadView.speedKmh = null
    }

    // ---------------------------------------------------------------- viagens gravadas

    /** Gravação e reprodução das viagens (criado no onCreate). */
    internal lateinit var trips: Trips
    /** Último rumo conhecido (graus): parado, o GPS não dá rumo e a cena não deve virar de lado. */
    private var lastBearing: Float? = null

    private val speedAlarm = SpeedAlarm()
    private val radarAlarm = RadarAlarm()

    /** A viagem gravada anda: posição, rumo e velocidade daquele dia no lugar do GPS. */
    private fun onReplayPoint(p: TripPoint) {
        p.bearing?.let { lastBearing = it } // só existe andando; parado, fica o último
        roadMap.onLocation(p.lat, p.lon, p.bearing ?: lastBearing)
        b.roadView.speedKmh = p.speedKmh
    }

    /** A reprodução começou ou acabou: o carro muda de lugar de repente, então tudo recomeça do zero. */
    private fun onReplayChanged() {
        if (trips.replaying && !roadMode) toggleRoad()
        lastBearing = null
        roadMap.route.forget()
        b.roadView.speedKmh = null
        syncGps()
        // "Fora do Wi-Fi da câmera" não interessa na reprodução; no fim volta, se não está ao vivo
        val live = b.livePill.visibility == View.VISIBLE
        b.overlay.visibility = if (trips.replaying || live || (roadMode && !phone)) View.GONE else View.VISIBLE
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_LOCATION && grantResults.any { it == PackageManager.PERMISSION_GRANTED }) syncGps()
        if (requestCode == REQ_CAMERA && grantResults.any { it == PackageManager.PERMISSION_GRANTED }) startPlayback()
        if (requestCode == CarPanel.REQUEST) car.onPermission(grantResults.any { it == PackageManager.PERMISSION_GRANTED })
    }

    /** As luzes do carro aparecem na Estrada (na demonstração são de mentira). */
    private fun onCarLights(l: CarPanel.Lights) {
        b.roadView.lightsKnown = l.known
        if (roadDemo) return
        b.roadView.turnLeft = l.left
        b.roadView.turnRight = l.right
        b.roadView.lowBeam = l.low
        b.roadView.highBeam = l.high
    }

    /** Pega um quadro do vídeo e manda analisar, sem travar a tela. */
    private fun grabAndDetect() {
        // aparelho quente: detecta em menos quadros para não travar (nível 3 = grave, 4 = crítico)
        val heat = thermalLevel()
        if (heat >= 3 && (++thermalTick % (if (heat >= 4) 4 else 2)) != 0) return
        // modo economia: metade dos quadros de detecção (o vídeo continua igual)
        if (prefs.getBoolean("economyMode", false) && (++economyTick % 2) != 0) return
        // de que lente é o quadro: a de ré não alimenta os avisos, e logo depois de uma troca não se sabe
        val rear = lens.rearFrame ?: return
        val front = lens.frontSure
        if (!roadMode && !front) return
        if (!useNative || vision.busy) return
        val tv = b.textureView
        if (!tv.isAvailable || tv.width == 0 || tv.height == 0 || videoW <= 0 || videoH <= 0) return
        // getBitmap() ignora a matriz de encaixe (setTransform): devolve o quadro inteiro da câmera
        // esticado no tamanho pedido. Pedindo na proporção do vídeo, sai o quadro certo, sem recorte.
        // (Antes recortava o "centro" achando que havia barras pretas e o detector via só a faixa
        // do meio da imagem, esticada na vertical.)
        // a câmera entrega o quadro na proporção do sensor; com a câmera do celular girada 90°,
        // a proporção "de pé" é a inversa
        val swapped = phoneCamMode && phoneRot % 180 == 90
        val rawW = if (swapped) videoH else videoW
        val rawH = if (swapped) videoW else videoH
        val w = RoadVision.FRAME_W
        val h = (w.toFloat() * rawH / rawW).toInt().coerceAtLeast(2)
        val raw = frameBmp?.takeIf { it.width == w && it.height == h }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { frameBmp = it }
        if (runCatching { tv.getBitmap(raw) }.isFailure) return
        // câmera do celular: gira o quadro para ficar em pé (o detector vê a cena como ela é)
        val bmp = if (phoneCamMode && phoneRot != 0) rotateBitmap(raw, phoneRot) else raw
        val focal = if (phoneCamMode) (phoneCam?.focal ?: 0f) * maxOf(bmp.width, bmp.height)
            else adasConfig.calibrationFPx * bmp.width / 640f
        vision.look(Frame(bmp, front, rear, phoneCamMode, focal, egoSpeed(), night = !sunUp, car.lights.left, car.lights.right))
    }

    /** O que o detector viu, já acompanhado entre quadros (os mesmos objetos do aviso de colisão). */
    private fun onObjects(objs: List<Tracked>, fps: Int, rear: Boolean) {
        if (!roadMode) return
        b.roadView.message = null
        b.roadView.fps = fps
        b.roadView.rearView = rear
        b.roadView.update(objs)
    }

    internal fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    /** Nível térmico do aparelho (0 = frio ... 4 = crítico); 0 em versões antigas do Android. */
    private fun thermalLevel(): Int =
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            getSystemService(android.os.PowerManager::class.java)?.currentThermalStatus ?: 0
        } else 0

    /** Gira um quadro em graus (0, 90, 180, 270) para ficar em pé. */
    private fun rotateBitmap(src: Bitmap, deg: Int): Bitmap {
        val m = Matrix().apply { postRotate(deg.toFloat()) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    /** Atalhos do ícone: Estrada / Câmeras / Ajustes. */
    private fun handleShortcutIntent(intent: Intent?) {
        when (intent?.action) {
            "com.dashlive.app.OPEN_ROAD" -> openRoad()
            "com.dashlive.app.OPEN_CAMERAS" -> pickCamera()
            "com.dashlive.app.OPEN_SETTINGS" -> settings.show()
        }
    }

    companion object {
        private val RETRY = Any()
        private val REAR = Any()
        private const val HEADUNIT_PKG = "com.andrerinas.headunitrevived"
        private const val REQ_LOCATION = 42
        private const val REQ_CAMERA = 44
        /** Todos os caminhos de vídeo que o app oficial da 70mai conhece. */
        private val SOURCES = listOf(
            "Canal 12 (principal)" to "/livestream/12",
            "Canal 13" to "/livestream/13",
            "Fonte av1" to "/liveRTSP/av1",
            "Fonte av2" to "/liveRTSP/av2",
            "Fonte av4" to "/liveRTSP/av4",
            "Fonte av5" to "/liveRTSP/av5",
            "Fonte v1" to "/liveRTSP/v1",
        )
    }
}
